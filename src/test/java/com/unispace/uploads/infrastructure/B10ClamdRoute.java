package com.unispace.uploads.infrastructure;

import com.unispace.uploads.application.UploadScanner;
import java.io.IOException;
import java.io.InputStream;

/** Changes only the scanner destination in the isolated acceptance process. */
public final class B10ClamdRoute implements UploadScanner, AutoCloseable {
    private final UploadScanner healthy;
    private ClamdUploadScanner disconnected;

    public B10ClamdRoute(UploadScanner healthy) {
        this.healthy = healthy;
    }

    public void disconnect(int unusedPort) {
        close();
        disconnected = new ClamdUploadScanner("127.0.0.1", unusedPort);
    }

    @Override
    public Verdict scan(InputStream bytes, long sizeBytes) throws IOException {
        return (disconnected == null ? healthy : disconnected).scan(bytes, sizeBytes);
    }

    @Override
    public void close() {
        if (disconnected != null) {
            disconnected.close();
            disconnected = null;
        }
    }
}
