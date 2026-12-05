package annotate4j.core.tests.roundtrip;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.dump.OutputStreamBuilder;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Round-trip guards for issue 05: a supported container field (declared type exactly
 * {@code List}/{@code Map}) followed by a trailer field must round-trip completely — the
 * container content and the trailer are read back and the stream ends exactly at the end of
 * the structure. A container silently read as zero bytes would misalign the trailer or leave
 * input bytes unconsumed, so both are asserted here.
 *
 * @author Eugene Savin
 */
public class ContainerWithTrailerRoundTripTest {

    @Test
    public void testListWithTrailerRoundTrip() throws Exception {
        IntListWithTrailerStruct toDump = new IntListWithTrailerStruct();
        toDump.setItems(Arrays.asList(1, -2));
        toDump.setTrailer(42);

        byte[] data = dump(toDump);
        ByteArrayInputStream in = new ByteArrayInputStream(data);
        IntListWithTrailerStruct loaded = (IntListWithTrailerStruct) new InputStreamLoader(in, new IntListWithTrailerStruct()).load();

        Assert.assertEquals(loaded.getItems(), Arrays.asList(1, -2),
                "the List<Integer> content must round-trip");
        Assert.assertEquals(loaded.getTrailer(), 42,
                "the trailer field after the container must stay in sync");
        Assert.assertEquals(in.available(), 0,
                "the load must consume the stream exactly to the end of the structure");
    }

    @Test
    public void testMapWithTrailerRoundTrip() throws Exception {
        MapWithTrailerStruct toDump = new MapWithTrailerStruct();
        toDump.getMap().put("k", 7);
        toDump.setTrailer(-1000);

        byte[] data = dump(toDump);
        ByteArrayInputStream in = new ByteArrayInputStream(data);
        MapWithTrailerStruct loaded = (MapWithTrailerStruct) new InputStreamLoader(in, new MapWithTrailerStruct()).load();

        Assert.assertEquals(loaded.getMap(), toDump.getMap(),
                "the Map<String, Integer> content must round-trip");
        Assert.assertEquals(loaded.getTrailer(), -1000,
                "the trailer field after the container must stay in sync");
        Assert.assertEquals(in.available(), 0,
                "the load must consume the stream exactly to the end of the structure");
    }

    private static byte[] dump(Object obj) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        new OutputStreamBuilder(bos).dump(obj);
        return bos.toByteArray();
    }

    public static class IntListWithTrailerStruct {
        @FieldOrder(index = 1)
        @ContainerSize(2)
        private List<Integer> items;

        @FieldOrder(index = 2)
        private int trailer;

        public List<Integer> getItems() {
            return items;
        }

        public void setItems(List<Integer> items) {
            this.items = items;
        }

        public int getTrailer() {
            return trailer;
        }

        public void setTrailer(int trailer) {
            this.trailer = trailer;
        }
    }

    public static class MapWithTrailerStruct {
        @FieldOrder(index = 1)
        @ContainerSize(1)
        private Map<String, Integer> map = new LinkedHashMap<>();

        @FieldOrder(index = 2)
        private int trailer;

        public Map<String, Integer> getMap() {
            return map;
        }

        public void setMap(Map<String, Integer> map) {
            this.map = map;
        }

        public int getTrailer() {
            return trailer;
        }

        public void setTrailer(int trailer) {
            this.trailer = trailer;
        }
    }
}
