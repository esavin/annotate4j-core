package annotate4j.core.bin.loader;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * Counts the bytes consumed from the underlying stream — read or skipped — so the loader can
 * tell an end of stream exactly at an element boundary (the normal termination of an
 * until-EOF container) from an end of stream in the middle of an element (a truncated
 * stream, issue 14). One instance wraps the stream of one load tree: every loader cloned
 * from the root shares it, so the position is exact for nested structures and container
 * elements as well.
 *
 * @author Eugene Savin
 */
class CountingInputStream extends FilterInputStream {

    private long count;

    CountingInputStream(InputStream in) {
        super(in);
    }

    @Override
    public int read() throws IOException {
        int b = super.read();
        if (b != -1) {
            count++;
        }
        return b;
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
        int n = super.read(b, off, len);
        if (n > 0) {
            count += n;
        }
        return n;
    }

    @Override
    public long skip(long n) throws IOException {
        long skipped = super.skip(n);
        if (skipped > 0) {
            count += skipped;
        }
        return skipped;
    }

    long getCount() {
        return count;
    }
}
