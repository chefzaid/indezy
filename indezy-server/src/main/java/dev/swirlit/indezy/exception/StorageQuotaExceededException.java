package dev.swirlit.indezy.exception;

/**
 * Raised when storing an uploaded file would exceed the user's storage quota. Answered with HTTP 413 Content Too Large.
 */
public class StorageQuotaExceededException extends RuntimeException {

    private final long usedBytes;
    private final long quotaBytes;
    private final long incomingBytes;

    public StorageQuotaExceededException(long usedBytes, long quotaBytes, long incomingBytes) {
        super(String.format(java.util.Locale.ROOT,
            "Storage quota exceeded (%.1f MB used of %.1f MB limit). Delete unused files to free space.",
            usedBytes / (1024.0 * 1024.0), quotaBytes / (1024.0 * 1024.0)));
        this.usedBytes = usedBytes;
        this.quotaBytes = quotaBytes;
        this.incomingBytes = incomingBytes;
    }

    public long getUsedBytes() {
        return usedBytes;
    }

    public long getQuotaBytes() {
        return quotaBytes;
    }

    public long getIncomingBytes() {
        return incomingBytes;
    }
}
