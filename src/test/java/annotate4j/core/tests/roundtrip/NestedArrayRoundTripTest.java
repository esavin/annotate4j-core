package annotate4j.core.tests.roundtrip;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.dump.OutputStreamBuilder;
import annotate4j.core.bin.dump.exceptions.FieldWriteException;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;

/**
 * Round-trip tests for arrays of nested annotated classes (audit follow-up): the loader
 * reads an object-array field element by element through {@code readContainerEntry} /
 * {@code readClassInstance}, so the dumper must write the same bytes. Previously
 * {@code OutputStreamBuilder.writeArray} handled only byte/int/short/long/String
 * components, so an object-array field fell through to {@code writeClassInstance}, which
 * found no ordered fields on the array class and silently wrote zero bytes - the stream
 * desynchronized on load. The cases that have no stream representation at all
 * (boolean/char/float/double arrays, arrays of arrays) must be rejected loudly with a
 * {@code FieldWriteException} instead of being written as zero bytes.
 *
 * @author Eugene Savin
 */
public class NestedArrayRoundTripTest {

    @Test
    public void testNestedClassArrayRoundTrip() throws Exception {
        NestedArrayStruct loaded = (NestedArrayStruct) load(dump(new NestedArrayStruct()), new NestedArrayStruct());
        Assert.assertEquals(loaded.getId(), 42);
        Assert.assertEquals(loaded.getItems().length, 2,
                "a @ContainerSize(value) array of nested annotated classes must round-trip");
        Assert.assertEquals(loaded.getItems()[0].getV(), 7);
        Assert.assertEquals(loaded.getItems()[1].getV(), -3);
        Assert.assertEquals(loaded.getTrailer(), 0x01020304,
                "the field after an object array must stay in sync");
    }

    @Test
    public void testNestedClassArrayDumpBytes() throws Exception {
        Assert.assertEquals(dump(new NestedArrayStruct()), new byte[]{
                        0, 0, 0, 42,                                        // id
                        0, 0, 0, 7,                                         // items[0].v
                        (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFD, // items[1].v = -3
                        1, 2, 3, 4},                                        // trailer
                "each object-array element must be dumped like a nested class instance - "
                        + "previously the whole array was silently written as zero bytes");
    }

    @Test
    public void testNestedClassArrayUntilEofRoundTrip() throws Exception {
        NestedArrayUntilEofStruct loaded = (NestedArrayUntilEofStruct) load(dump(new NestedArrayUntilEofStruct()), new NestedArrayUntilEofStruct());
        Assert.assertEquals(loaded.getId(), 42);
        Assert.assertEquals(loaded.getItems().length, 2,
                "a @ContainerSize(untilEof = true) array of nested annotated classes must round-trip");
        Assert.assertEquals(loaded.getItems()[0].getV(), 7);
        Assert.assertEquals(loaded.getItems()[1].getV(), -3);
    }

    @Test
    public void testBooleanArrayIsRejectedLoudly() throws Exception {
        try {
            dump(new BooleanArrayStruct());
            Assert.fail("a boolean[] field can not be represented in the stream and must be "
                    + "rejected with a FieldWriteException instead of being silently written as zero bytes");
        } catch (FieldWriteException expected) {
            // loud rejection instead of a silent zero-byte write
        }
    }

    @Test
    public void testArrayOfArraysIsRejectedLoudly() throws Exception {
        try {
            dump(new ArrayOfArraysStruct());
            Assert.fail("an array of arrays can not be read back (the loader can not instantiate "
                    + "array classes) and must be rejected with a FieldWriteException");
        } catch (FieldWriteException expected) {
            // loud rejection instead of a silent zero-byte write
        }
    }

    private static byte[] dump(Object obj) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        new OutputStreamBuilder(bos).dump(obj);
        return bos.toByteArray();
    }

    private static Object load(byte[] data, Object instance) throws Exception {
        return new InputStreamLoader(new ByteArrayInputStream(data), instance).load();
    }

    public static class NestedArrayStruct {
        @FieldOrder(index = 1)
        private int id = 42;

        @FieldOrder(index = 2)
        @ContainerSize(2)
        private Item[] items = {new Item(7), new Item(-3)};

        @FieldOrder(index = 3)
        private int trailer = 0x01020304;

        public int getId() {
            return id;
        }

        public void setId(int id) {
            this.id = id;
        }

        public Item[] getItems() {
            return items;
        }

        public void setItems(Item[] items) {
            this.items = items;
        }

        public int getTrailer() {
            return trailer;
        }

        public void setTrailer(int trailer) {
            this.trailer = trailer;
        }
    }

    public static class NestedArrayUntilEofStruct {
        @FieldOrder(index = 1)
        private int id = 42;

        @FieldOrder(index = 2)
        @ContainerSize(untilEof = true)
        private Item[] items = {new Item(7), new Item(-3)};

        public int getId() {
            return id;
        }

        public void setId(int id) {
            this.id = id;
        }

        public Item[] getItems() {
            return items;
        }

        public void setItems(Item[] items) {
            this.items = items;
        }
    }

    public static class BooleanArrayStruct {
        @FieldOrder(index = 1)
        @ContainerSize(2)
        private boolean[] flags = {true, false};

        public boolean[] getFlags() {
            return flags;
        }

        public void setFlags(boolean[] flags) {
            this.flags = flags;
        }
    }

    public static class ArrayOfArraysStruct {
        @FieldOrder(index = 1)
        @ContainerSize(1)
        private Item[][] matrix = {{new Item(7)}};

        public Item[][] getMatrix() {
            return matrix;
        }

        public void setMatrix(Item[][] matrix) {
            this.matrix = matrix;
        }
    }

    public static class Item {
        @FieldOrder(index = 1)
        private int v;

        public Item() {
        }

        public Item(int v) {
            this.v = v;
        }

        public int getV() {
            return v;
        }

        public void setV(int v) {
            this.v = v;
        }
    }
}
