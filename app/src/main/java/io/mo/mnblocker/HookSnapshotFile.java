package io.mo.mnblocker;

import android.system.ErrnoException;
import android.system.Os;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;

/** Publish a complete hook snapshot to readers which may already have the old file open. */
final class HookSnapshotFile {
    private HookSnapshotFile() {}

    static void write(File target, String text) throws IOException, ErrnoException {
        File directory = target.getParentFile();
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) {
            throw new IOException("Could not create " + directory);
        }
        File temp = File.createTempFile(target.getName(), ".tmp", directory);
        try {
            try (FileWriter writer = new FileWriter(temp)) {
                writer.write(text);
            }
            if (!temp.setReadable(true, false)) {
                throw new IOException("Could not set read permission on " + temp);
            }
            Os.rename(temp.getPath(), target.getPath());
        } finally {
            if (temp.exists()) temp.delete();
        }
    }
}
