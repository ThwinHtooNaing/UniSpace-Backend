package com.unispace.uploads.application;

import java.io.IOException;
import java.io.InputStream;

public interface UploadScanner {
    enum Verdict { CLEAN, REJECTED }

    /** A clean verdict requires reading the complete stream. */
    Verdict scan(InputStream bytes, long sizeBytes) throws IOException;
}
