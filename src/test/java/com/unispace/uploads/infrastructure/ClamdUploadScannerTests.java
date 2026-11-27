package com.unispace.uploads.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.unispace.uploads.application.UploadScanner;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class ClamdUploadScannerTests {
    @Test
    void readsCleanVerdictAfterStreamingAllObjectBytes() throws Exception {
        assertThat(scan("stream: OK\0")).isEqualTo(UploadScanner.Verdict.CLEAN);
    }

    @Test
    void rejectsMalwareAndFailsClosedOnErrorsOrAnUnterminatedResponse() throws Exception {
        assertThat(scan("stream: Eicar-Test-Signature FOUND\0")).isEqualTo(UploadScanner.Verdict.REJECTED);
        assertThatThrownBy(() -> scan("INSTREAM size limit exceeded. ERROR\0")).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> scan("stream: OK")).isInstanceOf(IOException.class);
    }

    private UploadScanner.Verdict scan(String response) throws Exception {
        var loop = InetAddress.getByName("127.0.0.1");
        try (var server = new ServerSocket(0, 1, loop);
             var executor = Executors.newVirtualThreadPerTaskExecutor();
             var scanner = new ClamdUploadScanner(loop.getHostAddress(), server.getLocalPort())) {
            byte[] content = "uploaded bytes".getBytes(StandardCharsets.US_ASCII);
            var remote = executor.submit(() -> {
                try (var connection = server.accept()) {
                    connection.setSoTimeout(3_000);
                    var input = new DataInputStream(connection.getInputStream());
                    assertThat(input.readNBytes(10)).isEqualTo("zINSTREAM\0".getBytes(StandardCharsets.US_ASCII));
                    assertThat(input.readInt()).isEqualTo(content.length);
                    assertThat(input.readNBytes(content.length)).isEqualTo(content);
                    assertThat(input.readInt()).isZero();
                    connection.getOutputStream().write(response.getBytes(StandardCharsets.US_ASCII));
                }
                return true;
            });
            try {
                return scanner.scan(new ByteArrayInputStream(content), content.length);
            } finally {
                remote.get(5, TimeUnit.SECONDS);
            }
        }
    }
}
