package annotate4j.core.tests.loader;

import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;

import static org.testng.Assert.assertTrue;
import static org.testng.Assert.fail;

/**
 * The loader must fail fast with a clear NullPointerException when constructed with
 * null arguments, instead of failing with an uninformative NPE deep inside load()
 * (issue 22).
 *
 * @author Eugene Savin
 */
public class InputStreamLoaderFailFastTest {

    @Test
    public void testNullInputStreamFailsFast() {
        try {
            new InputStreamLoader(null, new Object());
            fail("Expected NullPointerException for null input stream");
        } catch (NullPointerException e) {
            assertTrue(e.getMessage() != null && e.getMessage().contains("input stream"),
                    "NPE message must name the null argument, got: " + e.getMessage());
        }
    }

    @Test
    public void testNullInstanceFailsFast() {
        try {
            new InputStreamLoader(new ByteArrayInputStream(new byte[0]), null);
            fail("Expected NullPointerException for null structure instance");
        } catch (NullPointerException e) {
            assertTrue(e.getMessage() != null && e.getMessage().contains("instance"),
                    "NPE message must name the null argument, got: " + e.getMessage());
        }
    }
}
