package org.example;

import java.io.*;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class Main {

    private static final int PORT = 8080;
    private static final ExecutorService THREAD_POOL = Executors.newFixedThreadPool(5);

    interface Handler {
        HttpResponse handle(HttpRequest request) throws Exception;
    }

    private static final Map<String, Handler> ROUTES = new HashMap<>();

    static {
        ROUTES.put("GET:/hello", req -> HttpResponse.ok("Hello back from server.\n"));
    }

    public static void main(String[] args) {
        try (ServerSocket serverSocket = new ServerSocket(PORT)) {
            System.out.println("Listening on port " + PORT);

            while (true) {
                Socket client = serverSocket.accept();
                THREAD_POOL.submit(() -> handleClient(client));
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    private static void handleClient(Socket client) {
        try {
            client.setSoTimeout(10000);

            InputStream in = client.getInputStream();
            OutputStream out = client.getOutputStream();

            boolean keepAlive = true;
            int handled = 0;

            while (keepAlive && handled < 10) {
                HttpRequest request;

                try {
                    request = readRequest(in);
                } catch (IOException e) {
                    writeResponse(out, HttpResponse.badRequest());
                    break;
                }

                HttpResponse response = dispatch(request);
                writeResponse(out, response);

                keepAlive = request.isKeepAlive();
                handled++;
            }
        } catch (IOException e) {
            e.printStackTrace();
        } finally {
            try { client.close(); } catch (IOException ignored) {}
        }
    }

    private static HttpRequest readRequest(InputStream in) throws IOException {
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));

        String requestLine = reader.readLine();
        if (requestLine == null || requestLine.isEmpty()) {
            throw new IOException("Empty request");
        }

        String[] parts = requestLine.split(" ");
        if (parts.length != 3) {
            throw new IOException("Malformed request line");
        }

        HttpRequest request = new HttpRequest();
        request.method = parts[0];
        request.path = parts[1];
        request.version = parts[2];
        request.headers = new HashMap<>();

        String line;
        while ((line = reader.readLine()) != null && !line.isEmpty()) {
            String[] header = line.split(":", 2);
            request.headers.put(header[0].trim(), header[1].trim());
        }

        String contentLength = request.headers.get("Content-Length");
        if (contentLength != null) {
            int length = Integer.parseInt(contentLength);
            byte[] body = new byte[length];

            int read = 0;
            while (read < length) {
                int r = in.read(body, read, length - read);
                if (r == -1) break;
                read += r;
            }
            request.body = body;
        } else {
            request.body = new byte[0];
        }

        return request;
    }

    private static HttpResponse dispatch(HttpRequest request) {
        String key = request.method + ":" + request.path;
        Handler handler = ROUTES.get(key);

        if (handler == null) {
            return HttpResponse.notFound();
        }

        try {
            return handler.handle(request);
        } catch (Exception e) {
            e.printStackTrace();
            return HttpResponse.internalError();
        }
    }

    private static void writeResponse(OutputStream out, HttpResponse response) {
        try {
            out.write(response.toBytes());
            out.flush();
        } catch (IOException e) {
            e.printStackTrace();
        }
    }
}

class HttpRequest {
    String method;
    String path;
    String version;
    Map<String, String> headers;
    byte[] body;

    boolean isKeepAlive() {
        return !"close".equalsIgnoreCase(headers.get("Connection"));
    }
}

class HttpResponse {
    String version = "HTTP/1.1";
    int statusCode;
    String statusText;
    Map<String, String> headers = new HashMap<>();
    byte[] body;

    static HttpResponse ok(String text) {
        return of(200, "OK", text.getBytes(StandardCharsets.UTF_8), "text/plain");
    }

    static HttpResponse notFound() {
        return of(404, "Not Found",
                "404 Not Found\n".getBytes(StandardCharsets.UTF_8),
                "text/plain");
    }

    static HttpResponse badRequest() {
        return of(400, "Bad Request",
                "400 Bad Request\n".getBytes(StandardCharsets.UTF_8),
                "text/plain");
    }

    static HttpResponse internalError() {
        return of(500, "Internal Server Error",
                "500 Internal Server Error\n".getBytes(StandardCharsets.UTF_8),
                "text/plain");
    }

    static HttpResponse of(int code, String text, byte[] body, String contentType) {
        HttpResponse r = new HttpResponse();
        r.statusCode = code;
        r.statusText = text;
        r.body = body;

        r.headers.put("Content-Type", contentType + "; charset=utf-8");
        r.headers.put("Content-Length", String.valueOf(body.length));
        r.headers.put("Connection", "close");

        return r;
    }

    byte[] toBytes() {
        StringBuilder sb = new StringBuilder();

        sb.append(version)
                .append(" ")
                .append(statusCode)
                .append(" ")
                .append(statusText)
                .append("\r\n");

        for (var h : headers.entrySet()) {
            sb.append(h.getKey())
                    .append(": ")
                    .append(h.getValue())
                    .append("\r\n");
        }

        sb.append("\r\n");

        byte[] headerBytes = sb.toString().getBytes(StandardCharsets.UTF_8);
        byte[] response = new byte[headerBytes.length + body.length];

        System.arraycopy(headerBytes, 0, response, 0, headerBytes.length);
        System.arraycopy(body, 0, response, headerBytes.length, body.length);

        return response;
    }
}
