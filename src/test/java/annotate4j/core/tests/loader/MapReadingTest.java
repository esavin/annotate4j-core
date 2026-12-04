package annotate4j.core.tests.loader;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.util.HashMap;
import java.util.Map;

/**
 * Tests for GenericLoader.readMap: a Map field is read as @ContainerSize key/value pairs
 * (String keys are null-terminated, numeric values are big-endian by default). When the
 * getter returns null, the loader creates a HashMap and stores it through the setter looked
 * up by the field's declared type; a pre-initialized map is filled in place and the setter
 * is not called.
 * See issue 03 (readMap looked the setter up with List.class, so a Map field whose getter
 * returned null failed with FieldReadException).
 *
 * @author Eugene Savin
 */
public class MapReadingTest {

    @Test
    public void testMapWithoutPreinitializedMapIsSetThroughSetter() throws Exception {
        // stream: NUL-terminated key 'k', int value 5 (big-endian)
        byte[] data = {'k', 0, 0, 0, 0, 5};
        Object result = new InputStreamLoader(new ByteArrayInputStream(data), new MapStruct()).load();
        Map<String, Integer> map = ((MapStruct) result).getMap();
        Assert.assertNotNull(map, "Map field with a null getter must be created and stored through the setter");
        Assert.assertEquals(map.size(), 1, "@ContainerSize(1) must read exactly one key/value pair");
        Assert.assertEquals(map.get("k"), Integer.valueOf(5),
                "a pair must be read as a null-terminated key followed by a big-endian int");
    }

    @Test
    public void testMapWithMultipleEntries() throws Exception {
        // stream: 'a' NUL int 1, 'b' NUL int 2
        byte[] data = {'a', 0, 0, 0, 0, 1, 'b', 0, 0, 0, 0, 2};
        Object result = new InputStreamLoader(new ByteArrayInputStream(data), new TwoEntriesMapStruct()).load();
        Map<String, Integer> map = ((TwoEntriesMapStruct) result).getMap();
        Assert.assertNotNull(map, "Map field with a null getter must be created and stored through the setter");
        Assert.assertEquals(map.size(), 2, "@ContainerSize(2) must read exactly two key/value pairs");
        Assert.assertEquals(map.get("a"), Integer.valueOf(1));
        Assert.assertEquals(map.get("b"), Integer.valueOf(2));
    }

    @Test
    public void testPreinitializedMapIsFilledWithoutSetter() throws Exception {
        // stream: NUL-terminated key 'k', int value 5 (big-endian)
        byte[] data = {'k', 0, 0, 0, 0, 5};
        PreinitializedMapStruct struct = new PreinitializedMapStruct();
        Map<String, Integer> original = struct.getMap();
        Object result = new InputStreamLoader(new ByteArrayInputStream(data), struct).load();
        Assert.assertSame(((PreinitializedMapStruct) result).getMap(), original,
                "a pre-initialized map must be filled in place, not replaced");
        Assert.assertFalse(((PreinitializedMapStruct) result).isSetterCalled(),
                "the setter must not be called when the getter returns an existing map");
        Assert.assertEquals(original.get("k"), Integer.valueOf(5),
                "the pre-initialized map must receive the pair read from the stream");
    }

    public static class MapStruct {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private Map<String, Integer> map;

        public Map<String, Integer> getMap() {
            return map;
        }

        public void setMap(Map<String, Integer> map) {
            this.map = map;
        }
    }

    public static class TwoEntriesMapStruct {
        @FieldOrder(index = 1)
        @ContainerSize(value = 2)
        private Map<String, Integer> map;

        public Map<String, Integer> getMap() {
            return map;
        }

        public void setMap(Map<String, Integer> map) {
            this.map = map;
        }
    }

    public static class PreinitializedMapStruct {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private Map<String, Integer> map = new HashMap<>();
        private boolean setterCalled = false;

        public Map<String, Integer> getMap() {
            return map;
        }

        public void setMap(Map<String, Integer> map) {
            this.map = map;
            setterCalled = true;
        }

        public boolean isSetterCalled() {
            return setterCalled;
        }
    }
}
