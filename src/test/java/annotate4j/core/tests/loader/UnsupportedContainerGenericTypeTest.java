package annotate4j.core.tests.loader;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.exceptions.FieldReadException;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Map;

/**
 * Regression tests for issue 18 on the runtime side: the loader resolves the element,
 * key and value types of a container field with the same generic resolution rules as the
 * validators, so a raw, nested, wildcard or type-variable container generic that reaches
 * the loader without validation fails with a managed {@code FieldReadException} naming
 * the class, the field and the actual unsupported {@code Type} — never with an unchecked
 * {@code ClassCastException} from a blind {@code ParameterizedType}/{@code Class} cast.
 *
 * @author Eugene Savin
 */
public class UnsupportedContainerGenericTypeTest {

    @Test
    public void testRawListFieldFailsWithFieldReadException() throws Exception {
        expectFieldReadException(new RawListStruct(), "items", "java.util.List");
    }

    @Test
    public void testRawMapFieldFailsWithFieldReadException() throws Exception {
        expectFieldReadException(new RawMapStruct(), "map", "java.util.Map");
    }

    @Test
    public void testWildcardListFieldFailsWithFieldReadException() throws Exception {
        expectFieldReadException(new WildcardListStruct(), "items", "? extends java.lang.Number");
    }

    @Test
    public void testNestedMapValueFieldFailsWithFieldReadException() throws Exception {
        expectFieldReadException(new NestedMapValueStruct(), "map", "java.util.List<java.lang.String>");
    }

    private static void expectFieldReadException(Object instance, String fieldName, String typeNamePart)
            throws Exception {
        try {
            new InputStreamLoader(new ByteArrayInputStream(new byte[16]), instance).load();
            Assert.fail("Expected FieldReadException for " + instance.getClass().getName());
        } catch (FieldReadException e) {
            String message = e.getMessage() == null ? "" : e.getMessage();
            Assert.assertTrue(message.contains(instance.getClass().getName()),
                    "the message must name the class, got: " + message);
            Assert.assertTrue(message.contains(fieldName),
                    "the message must name the field, got: " + message);
            Assert.assertTrue(message.contains(typeNamePart),
                    "the message must name the actual unsupported type (expected '"
                            + typeNamePart + "'), got: " + message);
        }
    }

    public static class RawListStruct {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private List items;

        public List getItems() {
            return items;
        }

        public void setItems(List items) {
            this.items = items;
        }
    }

    public static class RawMapStruct {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private Map map;

        public Map getMap() {
            return map;
        }

        public void setMap(Map map) {
            this.map = map;
        }
    }

    public static class WildcardListStruct {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private List<? extends Number> items;

        public List<? extends Number> getItems() {
            return items;
        }

        public void setItems(List<? extends Number> items) {
            this.items = items;
        }
    }

    public static class NestedMapValueStruct {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private Map<String, List<String>> map;

        public Map<String, List<String>> getMap() {
            return map;
        }

        public void setMap(Map<String, List<String>> map) {
            this.map = map;
        }
    }
}
