package fr.moniptv.core;

import java.io.FileOutputStream;
import java.io.IOException;

/** Asks for written data to reach the drive now. */
public final class Disk {
    /** For the tests: behaves like a drive that refuses. */
    static volatile boolean refuses;

    private Disk() {}

    /**
     * Some USB drives, SD cards and network folders do not know this order and answer "sync failed", although the data are written.
     * It only protects against a power cut, so a refusal is not an error: real ones show when writing, closing, or in the size of the file.
     */
    public static boolean sync(FileOutputStream o) {
        try {
            if (refuses) throw new java.io.SyncFailedException("sync failed");
            o.getFD().sync();
            return true;
        } catch (IOException e) { return false; }
    }
}
