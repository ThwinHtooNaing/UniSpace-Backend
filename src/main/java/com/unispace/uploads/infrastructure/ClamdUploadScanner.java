package com.unispace.uploads.infrastructure;

import com.unispace.uploads.application.UploadScanner;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

final class ClamdUploadScanner implements UploadScanner, AutoCloseable {
    private final InetSocketAddress endpoint;
    private final ScheduledExecutorService timeouts = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("upload-scan-timeout").factory());

    ClamdUploadScanner(String host, int port) {
        endpoint = new InetSocketAddress(host, port);
    }

    @Override
    public Verdict scan(InputStream bytes, long sizeBytes) throws IOException {
        try (var socket = new Socket()) {
            var timeout = timeouts.schedule(() -> closeSocket(socket), 5, TimeUnit.MINUTES);
            try {
                socket.connect(endpoint, 5_000);
                socket.setSoTimeout(120_000);
                var output = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
                output.write("zINSTREAM\0".getBytes(StandardCharsets.US_ASCII));
                byte[] buffer = new byte[64 * 1024];
                long remaining = sizeBytes;
                while (remaining > 0) {
                    int count = bytes.read(buffer, 0, (int) Math.min(remaining, buffer.length));
                    if (count < 0) throw new IOException("Truncated object");
                    output.writeInt(count);
                    output.write(buffer, 0, count);
                    remaining -= count;
                }
                output.writeInt(0);
                output.flush();
                return verdict(socket.getInputStream());
            } finally {
                timeout.cancel(false);
            }
        }
    }

    private static Verdict verdict(InputStream input) throws IOException {
        var response = new ByteArrayOutputStream();
        for (int i = 0; i < 1024; i++) {
            int next = input.read();
            if (next < 0) break;
            if (next == 0) {
                String value = response.toString(StandardCharsets.US_ASCII);
                if (value.equals("stream: OK")) return Verdict.CLEAN;
                if (value.startsWith("stream: ") && value.endsWith(" FOUND")) return Verdict.REJECTED;
                break;
            }
            response.write(next);
        }
        throw new IOException("Scanner did not return a definitive verdict");
    }

    private static void closeSocket(Socket socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
            // The caller will observe a transport error or finish the scan.
        }
    }

    @Override
    public void close() {
        timeouts.shutdownNow();
    }
}
