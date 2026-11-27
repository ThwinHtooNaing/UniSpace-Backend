package com.unispace.uploads.application;

import java.io.BufferedInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;

final class UploadContent {
    private static final int HEADER_LIMIT = 4096;
    private static final byte[] OLE = HexFormat.of().parseHex("d0cf11e0a1b11ae1");

    private UploadContent() {}

    static boolean verify(UploadRules.Format format, InputStream source, long size, UploadScanner scanner)
            throws IOException {
        var stream = new BufferedInputStream(source);
        stream.mark(HEADER_LIMIT);
        byte[] header = stream.readNBytes((int) Math.min(HEADER_LIMIT, size));
        if (!matches(format, header, size)) return false;
        stream.reset();
        var evidence = format.category() == UploadRules.Category.PRESENTATION
                ? new PresentationEvidence(format, header) : null;
        var counted = new BoundedStream(stream, size, evidence);
        if (scanner.scan(counted, size) != UploadScanner.Verdict.CLEAN) return false;
        if (counted.remaining != 0 || stream.read() != -1) throw new IOException("Incomplete object verification");
        return evidence == null || evidence.matches();
    }

    static boolean matches(UploadRules.Format format, byte[] header, long size) {
        return switch (format) {
            case PDF -> header.length >= 8 && ascii(header, 0, 5).equals("%PDF-")
                    && (header[5] == '1' || header[5] == '2') && header[6] == '.'
                    && header[7] >= '0' && header[7] <= '9';
            case PPT -> header.length >= 512 && Arrays.equals(OLE, 0, OLE.length, header, 0, OLE.length)
                    && header[28] == (byte) 0xFE && header[29] == (byte) 0xFF
                    && (header[30] == 9 || header[30] == 12) && header[31] == 0;
            case PPTX -> header.length >= 30 && header[0] == 'P' && header[1] == 'K'
                    && header[2] == 3 && header[3] == 4;
            case MP4, MOV -> video(format, header, size);
        };
    }

    private static boolean video(UploadRules.Format format, byte[] header, long size) {
        int offset = 0;
        while (offset + 8 <= header.length) {
            long length = Integer.toUnsignedLong(ByteBuffer.wrap(header, offset, 4).getInt());
            String type = ascii(header, offset + 4, 4);
            if (length < 8 || length > size - offset) return false;
            if ("ftyp".equals(type) && length >= 16 && offset + length <= header.length) {
                String brand = ascii(header, offset + 8, 4);
                if (format == UploadRules.Format.MOV) return "qt  ".equals(brand);
                return brand.startsWith("iso") || brand.startsWith("mp4") || brand.equals("avc1")
                        || brand.equals("M4V ") || brand.equals("MSNV") || brand.equals("dash");
            }
            if (!"free".equals(type) && !"wide".equals(type) && !"skip".equals(type)) return false;
            if (length > header.length - offset) return false;
            offset += (int) length;
        }
        return false;
    }

    private static String ascii(byte[] bytes, int start, int count) {
        return new String(bytes, start, count, StandardCharsets.US_ASCII);
    }

    private static final class BoundedStream extends FilterInputStream {
        private long remaining;
        private final PresentationEvidence evidence;

        BoundedStream(InputStream input, long size, PresentationEvidence evidence) {
            super(input);
            remaining = size;
            this.evidence = evidence;
        }

        @Override
        public int read() throws IOException {
            if (remaining == 0) return -1;
            int result = in.read();
            if (result != -1) {
                remaining--;
                if (evidence != null) evidence.read(new byte[]{(byte) result}, 0, 1);
            }
            return result;
        }

        @Override
        public int read(byte[] bytes, int offset, int length) throws IOException {
            if (length == 0) return 0;
            if (remaining == 0) return -1;
            int count = in.read(bytes, offset, (int) Math.min(length, remaining));
            if (count > 0) {
                remaining -= count;
                if (evidence != null) evidence.read(bytes, offset, count);
            }
            return count;
        }

        @Override
        public long skip(long length) throws IOException {
            // A trusted scanner must read every byte to reach a clean verdict.
            return 0;
        }
    }
}
