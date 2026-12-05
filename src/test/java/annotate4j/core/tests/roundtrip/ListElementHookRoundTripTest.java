package annotate4j.core.tests.roundtrip;

import annotate4j.core.HasSubclass;
import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.dump.OutputStreamBuilder;
import annotate4j.core.bin.dump.exceptions.FieldWriteException;
import annotate4j.core.bin.exceptions.FieldReadException;
import annotate4j.core.bin.loader.InputStreamLoader;
import annotate4j.core.validation.ValidatorImpl;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * The list element hooks: a format whose stream entries do not map one-to-one to list
 * elements overrides {@code GenericLoader.addListElement} on the load side and
 * {@code OutputStreamBuilder.writeListElement} on the dump side, instead of copying
 * {@code readList} / {@code writeList}. The model is the Java constant pool: a two-slot
 * entry (a {@code CONSTANT_Long_info}) occupies two positions of the container but is kept
 * as one object followed by a {@code null} placeholder.
 *
 * @author Eugene Savin
 */
public class ListElementHookRoundTripTest {

    private static final byte WIDE_TAG = 5;

    /** A loader that knows the two-slot entry: it stores the placeholder and reports two positions. */
    private static class TwoSlotLoader extends InputStreamLoader {
        TwoSlotLoader(byte[] data, Object target) {
            super(new ByteArrayInputStream(data), target);
        }

        @Override
        protected long addListElement(Field f, List list, Object element) throws FieldReadException {
            if (element instanceof WideEntry) {
                list.add(element);
                list.add(null);          // the second slot of a two-slot entry carries no bytes
                return 2;
            }
            return super.addListElement(f, list, element);
        }
    }

    /** A dumper that knows the two-slot entry: it skips the placeholder of its second slot. */
    private static class TwoSlotBuilder extends OutputStreamBuilder {
        TwoSlotBuilder(OutputStream out) {
            super(out);
        }

        @Override
        protected void writeListElement(Field f, List list, int index) throws IOException, FieldWriteException {
            if (index > 0 && list.get(index) == null && list.get(index - 1) instanceof WideEntry) {
                return;                  // the placeholder: the entry was written at its own index
            }
            super.writeListElement(f, list, index);
        }
    }

    /** A loader whose hook fails: the failure must surface as it is. */
    private static class FailingHookLoader extends InputStreamLoader {
        FailingHookLoader(byte[] data, Object target) {
            super(new ByteArrayInputStream(data), target);
        }

        @Override
        protected long addListElement(Field f, List list, Object element) throws FieldReadException {
            throw new FieldReadException("hook failure for " + f.getName());
        }
    }

    // ------------------------------------------------------------------
    // structures
    // ------------------------------------------------------------------

    /** One position: a tag byte. Tag 5 selects the two-slot subclass, anything else the one-slot one. */
    public static class Entry implements HasSubclass<Entry> {
        @FieldOrder(index = 1)
        private byte tag;

        public byte getTag() {
            return tag;
        }

        public void setTag(byte tag) {
            this.tag = tag;
        }

        public Class<? extends Entry> getSubclass() {
            return tag == WIDE_TAG ? WideEntry.class : NarrowEntry.class;
        }

        public Collection<Class<? extends Entry>> getSubclasses() {
            return List.of(NarrowEntry.class, WideEntry.class);
        }
    }

    /** The final one-slot entry: a plain tag. */
    public static class NarrowEntry extends Entry {
    }

    /** Two positions: the tag byte plus a four-byte payload, then a position without bytes. */
    public static class WideEntry extends Entry {
        @FieldOrder(index = 2)
        private int payload;

        public int getPayload() {
            return payload;
        }

        public void setPayload(int payload) {
            this.payload = payload;
        }
    }

    public static class Table {
        @FieldOrder(index = 1)
        private short count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private List<Entry> entries = new ArrayList<Entry>();

        public short getCount() {
            return count;
        }

        public void setCount(short count) {
            this.count = count;
        }

        public List<Entry> getEntries() {
            return entries;
        }

        public void setEntries(List<Entry> entries) {
            this.entries = entries;
        }
    }

    public static class UntilEofTable {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
        private List<Entry> entries = new ArrayList<Entry>();

        public List<Entry> getEntries() {
            return entries;
        }
    }

    // ------------------------------------------------------------------
    // streams
    // ------------------------------------------------------------------

    /** count = 4 positions: A (1) + W (2) + B (1). */
    private static byte[] sizedStream() {
        return ByteBuffer.allocate(2 + 1 + 5 + 1).putShort((short) 4)
                .put((byte) 1).put(WIDE_TAG).putInt(0x01020304).put((byte) 2).array();
    }

    /** No count: A + W + B, the list is read until the end of the stream. */
    private static byte[] untilEofStream() {
        return ByteBuffer.allocate(1 + 5 + 1).put((byte) 1).put(WIDE_TAG).putInt(0x01020304)
                .put((byte) 2).array();
    }

    private static String describe(Object entry) {
        if (entry == null) {
            return "null";
        }
        return entry.getClass().getSimpleName() + "(" + ((Entry) entry).getTag()
                + (entry instanceof WideEntry ? "," + ((WideEntry) entry).getPayload() : "") + ")";
    }

    private static String describe(List<?> entries) {
        StringBuilder result = new StringBuilder("[");
        for (Object entry : entries) {
            result.append(result.length() == 1 ? "" : ", ").append(describe(entry));
        }
        return result.append("]").toString();
    }

    private static byte[] dump(Object structure) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new TwoSlotBuilder(out).dump(structure);
        return out.toByteArray();
    }

    // ------------------------------------------------------------------
    // tests
    // ------------------------------------------------------------------

    @Test
    public void testTheStructureIsValid() throws Exception {
        new ValidatorImpl().validate(Table.class);
        new ValidatorImpl().validateForDump(UntilEofTable.class);
    }

    @Test
    public void testWideEntryOccupiesTwoPositions() throws Exception {
        Table table = (Table) new TwoSlotLoader(sizedStream(), new Table()).load();
        Assert.assertEquals(table.getCount(), 4);
        Assert.assertEquals(describe(table.getEntries()),
                "[NarrowEntry(1), WideEntry(5,16909060), null, NarrowEntry(2)]",
                "the two-slot entry is one object followed by a placeholder, and the list holds one element per position");
        Assert.assertEquals(table.getEntries().size(), 4, "the list size is the number of positions, as the dumper's size check expects");
    }

    @Test
    public void testSizedLoopStopsAtTheDeclaredPositions() throws Exception {
        // count = 3: A (1 position) + W (2 positions) fills the container, nothing else is read
        byte[] data = ByteBuffer.allocate(2 + 1 + 5).putShort((short) 3).put((byte) 1).put(WIDE_TAG).putInt(7).array();
        Table table = (Table) new TwoSlotLoader(data, new Table()).load();
        Assert.assertEquals(describe(table.getEntries()), "[NarrowEntry(1), WideEntry(5,7), null]");
    }

    @Test
    public void testUntilEofListCountsPositions() throws Exception {
        UntilEofTable table = (UntilEofTable) new TwoSlotLoader(untilEofStream(), new UntilEofTable()).load();
        Assert.assertEquals(describe(table.getEntries()), "[NarrowEntry(1), WideEntry(5,16909060), null, NarrowEntry(2)]");
    }

    @Test
    public void testRoundTripThroughTheHooks() throws Exception {
        Table sized = new Table();
        sized.setCount((short) 4);
        sized.getEntries().addAll(java.util.Arrays.asList(entry((byte) 1), wide(0x01020304), null, entry((byte) 2)));
        Assert.assertEquals(dump(sized), sizedStream());

        UntilEofTable untilEof = new UntilEofTable();
        untilEof.getEntries().addAll(java.util.Arrays.asList(entry((byte) 1), wide(0x01020304), null, entry((byte) 2)));
        Assert.assertEquals(dump(untilEof), untilEofStream());

        // and what was dumped loads back unchanged
        Table back = (Table) new TwoSlotLoader(dump(sized), new Table()).load();
        Assert.assertEquals(describe(back.getEntries()), describe(sized.getEntries()));
    }

    @Test
    public void testPlainDumperRejectsThePlaceholder() throws Exception {
        // why the dump-side hook exists: the null contract rejects the placeholder when the
        // plain builder writes the list element by element
        Table table = (Table) new TwoSlotLoader(sizedStream(), new Table()).load();
        try {
            new OutputStreamBuilder(new ByteArrayOutputStream()).dump(table);
            Assert.fail("the plain builder has no notion of a placeholder");
        } catch (FieldWriteException e) {
            Assert.assertTrue(e.getMessage().contains("Can not write null value"), e.getMessage());
            Assert.assertTrue(e.getMessage().contains("entries[2]"), e.getMessage());
        }
    }

    @Test
    public void testANullThatIsNoPlaceholderIsStillRejected() throws Exception {
        // the placeholder rule of the test dumper is "a null right behind a two-slot entry";
        // any other null goes to the default path and keeps the null contract
        Table table = new Table();
        table.setCount((short) 2);
        table.getEntries().addAll(java.util.Arrays.asList(entry((byte) 1), null));
        try {
            dump(table);
            Assert.fail("a null that is no placeholder must be rejected");
        } catch (FieldWriteException e) {
            Assert.assertTrue(e.getMessage().contains("entries[1]"), e.getMessage());
        }
    }

    @Test
    public void testHookFailureFailsTheLoad() throws Exception {
        try {
            new FailingHookLoader(sizedStream(), new Table()).load();
            Assert.fail("a hook failure must surface as it is");
        } catch (FieldReadException e) {
            Assert.assertEquals(e.getMessage(), "hook failure for entries");
        }
    }

    @Test
    public void testImmutableContainerIsStillReported() throws Exception {
        // the hook stores into the list of the getter; an immutable one keeps the issue-28 report
        Table table = new Table();
        table.setEntries(List.of());
        try {
            new TwoSlotLoader(sizedStream(), table).load();
            Assert.fail("an immutable container must fail with the managed report");
        } catch (FieldReadException e) {
            Assert.assertTrue(e.getMessage().contains("is immutable"), e.getMessage());
        }
    }

    private static Entry entry(byte tag) throws Exception {
        Entry entry = new NarrowEntry();
        entry.setTag(tag);
        return entry;
    }

    private static WideEntry wide(int payload) throws Exception {
        WideEntry entry = new WideEntry();
        entry.setTag(WIDE_TAG);
        entry.setPayload(payload);
        return entry;
    }
}
