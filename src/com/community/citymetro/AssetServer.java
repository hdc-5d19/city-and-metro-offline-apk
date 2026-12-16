package com.community.citymetro;

import android.content.res.AssetManager;
import android.net.Uri;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

/**
 * 仅监听 127.0.0.1 的极简静态资源服务器。
 *
 * 为什么要有它：游戏的存档在 IndexedDB、设置和存档索引在 localStorage，而 WebView 的
 * IndexedDB / Worker 需要一个正常可用的 http(s) 源。file:// 会让 Worker 不可用；
 * 自定义 https 拦截虽然也能给出稳定源，但本游戏大量依赖 Worker，本地环回 HTTP 的
 * 兼容性最稳。端口在首次启动时随机挑选并持久化，因此 origin 在重启后保持不变，存档
 * 不会因为 origin 变化而“消失”。服务只绑定环回地址，不对外网开放。
 *
 * 同一进程内还有 /__save 端点，用来把游戏通过 <a download> 产生的 Blob（存档备份、
 * 海报等）写进手机的“下载”目录。该端点要求每次启动随机生成的 token，且只接受
 * 文本白名单内的请求头；路径遍历、超大请求体会被拒绝。
 */
final class AssetServer {

    interface SaveHandler {
        /** 把 body 保存到“下载”目录，返回用于提示的展示路径；失败抛异常。 */
        String save(String fileName, String mimeType, File body, long length) throws Exception;
    }

    private static final String TAG = "CityMetroServer";
    private static final int MAX_BODY = 64 * 1024 * 1024; // 64 MiB
    private static final byte[] CRLF = new byte[]{'\r', '\n'};

    private final AssetManager assets;
    private final String token;
    private final SaveHandler saveHandler;
    private final File tempDir;
    private final ExecutorService pool;
    private final Object startLock = new Object();

    private volatile ServerSocket serverSocket;
    private volatile boolean running;
    private volatile int port = -1;
    private Thread acceptThread;

    AssetServer(AssetManager assets, String token, SaveHandler saveHandler, File tempDir) {
        this.assets = assets;
        this.token = token;
        this.saveHandler = saveHandler;
        this.tempDir = tempDir;
        this.pool = Executors.newFixedThreadPool(16, new ThreadFactory() {
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "cm-asset");
                t.setDaemon(true);
                return t;
            }
        });
    }

    /** 绑定环回地址的指定端口（0 表示由系统挑选空闲端口）。 */
    int start(int requestedPort) throws IOException {
        synchronized (startLock) {
            if (running) throw new IllegalStateException("server already running");
            ServerSocket ss = new ServerSocket();
            try {
                ss.setReuseAddress(true);
                ss.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), requestedPort), 64);
            } catch (IOException e) {
                try { ss.close(); } catch (IOException ignored) { }
                throw e;
            }
            serverSocket = ss;
            port = ss.getLocalPort();
            running = true;
            acceptThread = new Thread(new Runnable() {
                @Override
                public void run() { acceptLoop(); }
            }, "cm-accept");
            acceptThread.setDaemon(true);
            acceptThread.start();
            return port;
        }
    }

    int getPort() { return port; }

    void stop() {
        synchronized (startLock) {
            running = false;
            ServerSocket ss = serverSocket;
            serverSocket = null;
            if (ss != null) {
                try { ss.close(); } catch (IOException ignored) { }
            }
        }
        pool.shutdownNow();
    }

    private void acceptLoop() {
        ServerSocket ss = serverSocket;
        while (running && ss != null && !ss.isClosed()) {
            final Socket socket;
            try {
                socket = ss.accept();
            } catch (SocketException e) {
                break;
            } catch (IOException e) {
                if (!running) break;
                Log.w(TAG, "accept failed", e);
                continue;
            }
            try {
                socket.setTcpNoDelay(true);
                pool.execute(new Runnable() {
                    @Override
                    public void run() { handle(socket); }
                });
            } catch (RejectedExecutionException e) {
                closeQuietly(socket);
            } catch (IOException e) {
                Log.w(TAG, "socket setup failed", e);
                closeQuietly(socket);
            }
        }
    }

    private void handle(Socket socket) {
        InputStream in = null;
        OutputStream out = null;
        try {
            socket.setSoTimeout(30000);
            in = new BufferedInputStream(socket.getInputStream(), 32768);
            out = new BufferedOutputStream(socket.getOutputStream(), 65536);

            String requestLine = readLine(in);
            if (requestLine == null || requestLine.isEmpty()) return;
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) {
                sendText(out, 400, "Bad Request");
                return;
            }
            String method = parts[0].toUpperCase(Locale.US);
            String target = parts[1];

            Map<String, String> headers = new HashMap<String, String>();
            String line;
            int count = 0;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                if (++count > 200) {
                    sendText(out, 431, "Request Header Fields Too Large");
                    return;
                }
                int idx = line.indexOf(':');
                if (idx > 0) {
                    headers.put(line.substring(0, idx).trim().toLowerCase(Locale.US),
                            line.substring(idx + 1).trim());
                }
            }

            Uri uri;
            try {
                uri = Uri.parse(target);
            } catch (Exception e) {
                sendText(out, 400, "Bad Request");
                return;
            }
            String path = uri.getPath();
            if (path == null || path.isEmpty()) path = "/";
            String clean = sanitizePath(path);
            if (clean == null) {
                sendText(out, 400, "Bad Request");
                return;
            }
            if (clean.isEmpty()) clean = "index.html";

            if ("POST".equals(method) && "/__save".equals("/" + clean)) {
                handleSave(in, out, headers);
                return;
            }
            if (!"GET".equals(method) && !"HEAD".equals(method)) {
                sendText(out, 405, "Method Not Allowed");
                return;
            }
            if ("/__save".equals("/" + clean)) {
                sendText(out, 405, "Method Not Allowed");
                return;
            }
            serveAsset(out, clean, "HEAD".equals(method));
        } catch (TooLargeException e) {
            try { sendText(out, 413, "Payload Too Large"); } catch (Exception ignored) { }
        } catch (IOException e) {
            // 连接断开、WebView 取消加载等都很常见，不当作错误刷日志。
            if (running && !(e instanceof SocketException)) Log.w(TAG, "request failed", e);
        } catch (Exception e) {
            Log.w(TAG, "request failed", e);
            try { sendText(out, 500, "Internal Server Error"); } catch (Exception ignored) { }
        } finally {
            if (out != null) {
                try { out.flush(); } catch (IOException ignored) { }
            }
            if (in != null) {
                try { in.close(); } catch (IOException ignored) { }
            }
            closeQuietly(socket);
        }
    }

    /** 归一化并校验路径；包含 ..、反斜杠、NUL 时返回 null。 */
    private static String sanitizePath(String rawPath) {
        if (rawPath == null) return null;
        if (rawPath.indexOf('\0') >= 0 || rawPath.indexOf('\\') >= 0) return null;
        String p = rawPath;
        while (p.startsWith("/")) p = p.substring(1);
        if (p.isEmpty()) return "";
        String[] segs = p.split("/");
        StringBuilder sb = new StringBuilder();
        for (String seg : segs) {
            if (seg.equals("..") || seg.equals(".")) return null;
            if (seg.isEmpty()) continue;
            if (sb.length() > 0) sb.append('/');
            sb.append(seg);
        }
        return sb.toString();
    }

    private void serveAsset(OutputStream out, String clean, boolean head) throws IOException {
        InputStream fileIn;
        try {
            fileIn = assets.open("web/" + clean, AssetManager.ACCESS_STREAMING);
        } catch (IOException e) {
            sendText(out, 404, "Not Found: " + clean);
            return;
        }
        try {
            String mime = mimeType(clean);
            if (head) {
                String headText = "HTTP/1.1 200 OK\r\n"
                        + "Content-Type: " + mime + "\r\n"
                        + "Cache-Control: no-store\r\n"
                        + "X-Content-Type-Options: nosniff\r\n"
                        + "Connection: close\r\n\r\n";
                out.write(headText.getBytes(StandardCharsets.UTF_8));
                out.flush();
                return;
            }
            String headText = "HTTP/1.1 200 OK\r\n"
                    + "Content-Type: " + mime + "\r\n"
                    + "Cache-Control: no-store\r\n"
                    + "X-Content-Type-Options: nosniff\r\n"
                    + "Transfer-Encoding: chunked\r\n"
                    + "Connection: close\r\n\r\n";
            out.write(headText.getBytes(StandardCharsets.UTF_8));
            byte[] buf = new byte[65536];
            int n;
            while ((n = fileIn.read(buf)) > 0) {
                out.write(Integer.toHexString(n).getBytes(StandardCharsets.US_ASCII));
                out.write(CRLF);
                out.write(buf, 0, n);
                out.write(CRLF);
            }
            out.write("0\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            out.flush();
        } finally {
            try { fileIn.close(); } catch (IOException ignored) { }
        }
    }

    private void handleSave(InputStream in, OutputStream out, Map<String, String> headers) throws IOException {
        String supplied = headers.get("x-cm-token");
        if (supplied == null || !MessageDigest.isEqual(
                token.getBytes(StandardCharsets.UTF_8), supplied.getBytes(StandardCharsets.UTF_8))) {
            sendText(out, 403, "Forbidden");
            return;
        }
        String nameEnc = headers.get("x-cm-filename");
        if (nameEnc == null || nameEnc.trim().isEmpty()) {
            sendText(out, 400, "Missing filename");
            return;
        }
        String fileName;
        String mime;
        try {
            fileName = URLDecoder.decode(nameEnc, "UTF-8");
            String mimeEnc = headers.get("x-cm-mime");
            mime = (mimeEnc == null || mimeEnc.isEmpty()) ? "application/octet-stream"
                    : URLDecoder.decode(mimeEnc, "UTF-8");
        } catch (Exception e) {
            sendText(out, 400, "Bad encoding");
            return;
        }

        String expect = headers.get("expect");
        if (expect != null && expect.equalsIgnoreCase("100-continue")) {
            out.write("HTTP/1.1 100 Continue\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            out.flush();
        }

        File temp = null;
        try {
            if (!tempDir.exists()) tempDir.mkdirs();
            temp = File.createTempFile("cm-download-", ".tmp", tempDir);
            long length = readBody(in, headers, temp);
            String displayPath = saveHandler.save(fileName, mime, temp, length);
            String body = "{\"ok\":true,\"path\":" + jsonString(displayPath) + "}";
            sendJson(out, 200, body);
            Log.i(TAG, "download saved: " + displayPath + " (" + length + " bytes)");
        } catch (TooLargeException e) {
            sendText(out, 413, "Payload Too Large");
        } catch (Exception e) {
            Log.w(TAG, "save failed", e);
            String msg = e.getMessage();
            if (msg == null) msg = e.getClass().getSimpleName();
            sendJson(out, 500, "{\"ok\":false,\"error\":" + jsonString(msg) + "}");
        } finally {
            if (temp != null) {
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
            }
        }
    }

    private long readBody(InputStream in, Map<String, String> headers, File dest) throws IOException {
        String te = headers.get("transfer-encoding");
        long total = 0;
        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(dest), 65536)) {
            if (te != null && te.toLowerCase(Locale.US).contains("chunked")) {
                while (true) {
                    String sizeLine = readLine(in);
                    if (sizeLine == null) throw new EOFException("unexpected end of chunked body");
                    int semi = sizeLine.indexOf(';');
                    if (semi >= 0) sizeLine = sizeLine.substring(0, semi);
                    sizeLine = sizeLine.trim();
                    long size;
                    try {
                        size = Long.parseLong(sizeLine, 16);
                    } catch (NumberFormatException e) {
                        throw new IOException("bad chunk size");
                    }
                    if (size == 0) {
                        String trailer;
                        while ((trailer = readLine(in)) != null && !trailer.isEmpty()) {
                            // 忽略 trailer
                        }
                        break;
                    }
                    if (size < 0 || total + size > MAX_BODY) throw new TooLargeException();
                    copyExactly(in, out, size);
                    total += size;
                    String term = readLine(in);
                    if (term == null) throw new EOFException("unexpected end of chunk terminator");
                }
                return total;
            }

            String cl = headers.get("content-length");
            if (cl != null) {
                long len;
                try {
                    len = Long.parseLong(cl.trim());
                } catch (NumberFormatException e) {
                    throw new IOException("bad content-length");
                }
                if (len < 0) throw new IOException("bad content-length");
                if (len > MAX_BODY) throw new TooLargeException();
                copyExactly(in, out, len);
                return len;
            }

            // 既没有 Content-Length 也没有 chunked：读到 EOF（上限保护）。
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > MAX_BODY) throw new TooLargeException();
                out.write(buf, 0, n);
            }
            return total;
        }
    }

    private static void copyExactly(InputStream in, OutputStream out, long length) throws IOException {
        byte[] buf = new byte[65536];
        long remaining = length;
        while (remaining > 0) {
            int want = (int) Math.min(buf.length, remaining);
            int n = in.read(buf, 0, want);
            if (n < 0) throw new EOFException("unexpected end of request body");
            out.write(buf, 0, n);
            remaining -= n;
        }
    }

    private static void sendText(OutputStream out, int status, String text) throws IOException {
        if (out == null) return;
        byte[] body = text.getBytes(StandardCharsets.UTF_8);
        String head = "HTTP/1.1 " + status + " " + reason(status) + "\r\n"
                + "Content-Type: text/plain; charset=utf-8\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "X-Content-Type-Options: nosniff\r\n"
                + "Connection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.UTF_8));
        out.write(body);
        out.flush();
    }

    private static void sendJson(OutputStream out, int status, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        String head = "HTTP/1.1 " + status + " " + reason(status) + "\r\n"
                + "Content-Type: application/json; charset=utf-8\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "X-Content-Type-Options: nosniff\r\n"
                + "Connection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.UTF_8));
        out.write(body);
        out.flush();
    }

    private static String reason(int status) {
        switch (status) {
            case 200: return "OK";
            case 400: return "Bad Request";
            case 403: return "Forbidden";
            case 404: return "Not Found";
            case 405: return "Method Not Allowed";
            case 413: return "Payload Too Large";
            case 431: return "Request Header Fields Too Large";
            case 500: return "Internal Server Error";
            default: return "Error";
        }
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream(128);
        int b;
        boolean any = false;
        while ((b = in.read()) != -1) {
            any = true;
            if (b == '\n') break;
            if (b != '\r') buf.write(b);
            if (buf.size() > 16384) throw new IOException("HTTP line too long");
        }
        if (!any) return null;
        return new String(buf.toByteArray(), StandardCharsets.ISO_8859_1);
    }

    private static String mimeType(String path) {
        String p = path.toLowerCase(Locale.US);
        if (p.endsWith(".html") || p.endsWith(".htm")) return "text/html; charset=utf-8";
        if (p.endsWith(".js") || p.endsWith(".mjs")) return "application/javascript; charset=utf-8";
        if (p.endsWith(".css")) return "text/css; charset=utf-8";
        if (p.endsWith(".json")) return "application/json; charset=utf-8";
        if (p.endsWith(".txt")) return "text/plain; charset=utf-8";
        if (p.endsWith(".md")) return "text/markdown; charset=utf-8";
        if (p.endsWith(".png")) return "image/png";
        if (p.endsWith(".webp")) return "image/webp";
        if (p.endsWith(".jpg") || p.endsWith(".jpeg")) return "image/jpeg";
        if (p.endsWith(".svg")) return "image/svg+xml";
        if (p.endsWith(".ico")) return "image/x-icon";
        if (p.endsWith(".woff2")) return "font/woff2";
        if (p.endsWith(".ttf")) return "font/ttf";
        if (p.endsWith(".wasm")) return "application/wasm";
        return "application/octet-stream";
    }

    private static String jsonString(String s) {
        if (s == null) return "null";
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        return sb.append('"').toString();
    }

    private static void closeQuietly(Socket socket) {
        if (socket != null) {
            try { socket.close(); } catch (IOException ignored) { }
        }
    }

    private static final class TooLargeException extends IOException {
        TooLargeException() { super("payload too large"); }
    }
}
