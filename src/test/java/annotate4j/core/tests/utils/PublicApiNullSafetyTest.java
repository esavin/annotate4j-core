package annotate4j.core.tests.utils;

import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.dump.OutputStreamBuilder;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.util.HashMap;
import java.util.Map;

/**
 * The public entry points must not leak a bare {@code NullPointerException} from a missing
 * argument: {@code new OutputStreamBuilder(null)} used to accept the null stream and fail
 * on the first write, and {@code InputStreamLoader.injectVariable} dereferenced a null
 * value of the injection map.
 *
 * @author Eugene Savin
 */
public class PublicApiNullSafetyTest {

    public static class Target {
        @FieldOrder(index = 1)
        private int width;

        public int getWidth() {
            return width;
        }

        public void setWidth(int width) {
            this.width = width;
        }
    }

    @Test
    public void testNullOutputStreamIsRejectedByTheConstructor() {
        try {
            new OutputStreamBuilder(null);
            Assert.fail("a null output stream must be rejected by the constructor");
        } catch (NullPointerException e) {
            Assert.assertTrue(e.getMessage().contains("output stream"), e.getMessage());
        }
    }

    @Test
    public void testNullInjectionValueIsSkipped() throws Exception {
        Target target = new Target();
        target.setWidth(7);
        Map<String, Object> variables = new HashMap<String, Object>();
        variables.put("width", null);
        InputStreamLoader.injectVariable(target, variables);
        Assert.assertEquals(target.getWidth(), 7, "a null value must inject nothing and change nothing");
    }

    @Test
    public void testNullInjectionMapInjectsNothing() throws Exception {
        Target target = new Target();
        InputStreamLoader.injectVariable(target, null);
        InputStreamLoader.injectVariable(target, new HashMap<String, Object>());
        Assert.assertEquals(target.getWidth(), 0);
    }

    @Test
    public void testANonNullValueIsStillInjected() throws Exception {
        Target target = new Target();
        Map<String, Object> variables = new HashMap<String, Object>();
        variables.put("width", 9);
        InputStreamLoader.injectVariable(target, variables);
        Assert.assertEquals(target.getWidth(), 9);
    }

    @Test
    public void testNullInjectableIsRejected() throws Exception {
        try {
            InputStreamLoader.injectVariable(null, new HashMap<String, Object>());
            Assert.fail("a null injectable must be rejected");
        } catch (NullPointerException e) {
            Assert.assertTrue(e.getMessage().contains("injectable"), e.getMessage());
        }
    }
}
