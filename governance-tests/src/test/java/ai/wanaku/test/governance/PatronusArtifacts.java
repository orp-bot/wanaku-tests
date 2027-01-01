package ai.wanaku.test.governance;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Path;

/** Changes and reads single bytes of the large Patronus artifacts without loading the files. */
final class PatronusArtifacts {

    private PatronusArtifacts() {}

    /** Inverts the last byte of the file, keeps the file size, and returns the new byte value. */
    static int changeLastByte(Path artifact) throws IOException {
        try (RandomAccessFile file = new RandomAccessFile(artifact.toFile(), "rw")) {
            long lastPosition = file.length() - 1;
            file.seek(lastPosition);
            int changed = file.readUnsignedByte() ^ 0xFF;
            file.seek(lastPosition);
            file.writeByte(changed);
            return changed;
        }
    }

    static int lastByte(Path artifact) throws IOException {
        try (RandomAccessFile file = new RandomAccessFile(artifact.toFile(), "r")) {
            file.seek(file.length() - 1);
            return file.readUnsignedByte();
        }
    }
}
