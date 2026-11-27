package com.unispace.uploads.application;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/** Bounded container evidence collected from the same stream sent to the scanner. */
final class PresentationEvidence {
    private static final int MAX_ZIP_DIRECTORY = 1024 * 1024;
    private static final int MAX_ZIP_TAIL = MAX_ZIP_DIRECTORY + 65_557;
    private static final int MAX_ZIP_ENTRIES = 8_192;
    private final byte[] buffer;
    private final long sectorOffset;
    private long position;

    PresentationEvidence(UploadRules.Format format, byte[] header) {
        if (format == UploadRules.Format.PPT) {
            var fields = littleEndian(header);
            int sectorSize = 1 << fields.getShort(30);
            sectorOffset = (Integer.toUnsignedLong(fields.getInt(48)) + 1) * sectorSize;
            buffer = new byte[sectorSize];
        } else {
            sectorOffset = -1;
            buffer = new byte[MAX_ZIP_TAIL];
        }
    }

    void read(byte[] bytes, int offset, int length) {
        if (sectorOffset >= 0) {
            long start = Math.max(position, sectorOffset);
            long end = Math.min(position + length, sectorOffset + buffer.length);
            if (start < end) {
                System.arraycopy(bytes, offset + (int) (start - position), buffer,
                        (int) (start - sectorOffset), (int) (end - start));
            }
        } else {
            if (length >= buffer.length) {
                offset += length - buffer.length;
                position += length - buffer.length;
                length = buffer.length;
            }
            int destination = (int) (position % buffer.length);
            int first = Math.min(length, buffer.length - destination);
            System.arraycopy(bytes, offset, buffer, destination, first);
            System.arraycopy(bytes, offset + first, buffer, 0, length - first);
        }
        position += length;
    }

    boolean matches() {
        if (sectorOffset >= 0) {
            if (sectorOffset + buffer.length > position) return false;
            var fields = littleEndian(buffer);
            String required = "PowerPoint Document";
            for (int entry = 0; entry < buffer.length; entry += 128) {
                int nameBytes = Short.toUnsignedInt(fields.getShort(entry + 64));
                if (nameBytes == (required.length() + 1) * 2 && buffer[entry + 66] == 2
                        && new String(buffer, entry, nameBytes - 2, StandardCharsets.UTF_16LE).equals(required)) {
                    return true;
                }
            }
            return false;
        }
        int length = (int) Math.min(position, buffer.length);
        int start = (int) ((position - length) % buffer.length);
        byte[] tail = new byte[length];
        int first = Math.min(length, buffer.length - start);
        System.arraycopy(buffer, start, tail, 0, first);
        System.arraycopy(buffer, 0, tail, first, length - first);
        return zipDirectory(tail, position - length);
    }

    private static boolean zipDirectory(byte[] tail, long base) {
        var fields = littleEndian(tail);
        for (int end = tail.length - 22; end >= Math.max(0, tail.length - 65_557); end--) {
            if (fields.getInt(end) != 0x06054b50
                    || end + 22 + Short.toUnsignedInt(fields.getShort(end + 20)) != tail.length) continue;
            int entries = Short.toUnsignedInt(fields.getShort(end + 10));
            long length = Integer.toUnsignedLong(fields.getInt(end + 12));
            long offset = Integer.toUnsignedLong(fields.getInt(end + 16));
            if (fields.getInt(end + 4) != 0 || Short.toUnsignedInt(fields.getShort(end + 8)) != entries
                    || entries < 2 || entries > MAX_ZIP_ENTRIES || length > MAX_ZIP_DIRECTORY
                    || offset < base || offset + length != base + end) return false;
            return powerPointEntries(tail, fields, (int) (offset - base), end, entries, offset);
        }
        return false;
    }

    private static boolean powerPointEntries(byte[] tail, ByteBuffer fields, int cursor, int end,
                                            int entries, long directoryOffset) {
        boolean presentation = false;
        boolean contentTypes = false;
        for (int index = 0; index < entries; index++) {
            if (cursor + 46 > end || fields.getInt(cursor) != 0x02014b50) return false;
            int flags = Short.toUnsignedInt(fields.getShort(cursor + 8));
            int nameLength = Short.toUnsignedInt(fields.getShort(cursor + 28));
            int extraLength = Short.toUnsignedInt(fields.getShort(cursor + 30));
            int commentLength = Short.toUnsignedInt(fields.getShort(cursor + 32));
            int endOfEntry = cursor + 46 + nameLength + extraLength + commentLength;
            long localOffset = Integer.toUnsignedLong(fields.getInt(cursor + 42));
            if ((flags & 1) != 0 || endOfEntry > end || localOffset + 30 > directoryOffset) return false;
            String name = new String(tail, cursor + 46, nameLength, StandardCharsets.UTF_8);
            if (name.equals("ppt/presentation.xml")) {
                if (presentation) return false;
                presentation = true;
            } else if (name.equals("[Content_Types].xml")) {
                if (contentTypes) return false;
                contentTypes = true;
            }
            cursor = endOfEntry;
        }
        return cursor == end && presentation && contentTypes;
    }

    private static ByteBuffer littleEndian(byte[] bytes) {
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
    }
}
