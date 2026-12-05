package annotate4j.core.tests.loader;

import annotate4j.core.HasSubclass;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.annotation.Inject;
import annotate4j.core.bin.dump.OutputStreamBuilder;
import annotate4j.core.bin.loader.InputStreamLoader;
import annotate4j.core.validation.ValidatorImpl;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * A class switch must not overwrite the values a structure read from the stream.
 * {@code ClassSwitcherImpl.switchClass} used to inject the inherited injection map into
 * the already populated parent instance before asking it for the subclass. The loader
 * had injected the same values when it created the instance (before its fields were
 * read), so the second injection could only do harm: a structure field named like an
 * injected variable lost its stream value and got the ancestor's one, and a root
 * structure whose {@code @Inject} named a field read <i>later</i> lost that field's
 * value too (the map still held the pre-read default).
 *
 * @author Eugene Savin
 */
public class ClassSwitchInjectionPreservesStreamValuesTest {

    /**
     * Stream layout: {@code outer.width = 10}, {@code outer.tag = 42}, then the two inner
     * structures, each reading its own {@code width = 99}; the switched one continues with
     * {@code extra = 7}. Both {@code width} and {@code tag} are injected into them.
     */
    private static byte[] nestedStream() {
        return ByteBuffer.allocate(5 * 4).putInt(10).putInt(42).putInt(99).putInt(99).putInt(7).array();
    }

    @Test
    public void testSwitchedStructureKeepsItsOwnStreamValue() throws Exception {
        Object loaded = new InputStreamLoader(new ByteArrayInputStream(nestedStream()), new InjectOuter()).load();
        Assert.assertTrue(loaded instanceof InjectOuter, "the root is not switchable");
        InjectOuter outer = (InjectOuter) loaded;
        Assert.assertEquals(outer.getWidth(), 10);
        Assert.assertEquals(outer.getTag(), 42);
        Assert.assertEquals(outer.getPlain().getWidth(), 99,
                "the control structure (no class switch) keeps its stream value");
        SwitchInner switched = outer.getSwitched();
        Assert.assertTrue(switched instanceof SwitchInnerChild, "the inner structure must be switched");
        Assert.assertEquals(switched.getWidth(), 99,
                "a switched structure must keep the value read from the stream, not the injected one");
        Assert.assertEquals(((SwitchInnerChild) switched).getExtra(), 7,
                "the fields read after the switch must be present");
    }

    @Test
    public void testListElementsAreNotOverwrittenEither() throws Exception {
        // the same through a container: every element is a switched structure and reads
        // its own width, then the extra field of the subclass
        ListOuter outer = (ListOuter) new InputStreamLoader(
                new ByteArrayInputStream(ByteBuffer.allocate(4 * 5).putInt(10).putInt(21).putInt(7).putInt(22).putInt(8).array()),
                new ListOuter()).load();
        Assert.assertEquals(outer.getItems().size(), 2);
        Assert.assertEquals(outer.getItems().get(0).getWidth(), 21, "element 0 keeps its stream value");
        Assert.assertEquals(outer.getItems().get(1).getWidth(), 22, "element 1 keeps its stream value");
    }

    @Test
    public void testRootSwitchKeepsAFieldReadAfterTheInjectDeclaration() throws Exception {
        // payload = 77, marker.width = 0, kind = 55: the @Inject on 'marker' captures the
        // pre-read default of 'kind' (0) into the map, then 'kind' is read as 55 from the
        // stream. The class switch of the root must not write the stale 0 back.
        byte[] data = ByteBuffer.allocate(4 * 4).putInt(77).putInt(0).putInt(55).putInt(66).array();
        Object loaded = new InputStreamLoader(new ByteArrayInputStream(data), new RootSwitch()).load();
        RootSwitch root = (RootSwitch) loaded;
        Assert.assertTrue(loaded instanceof RootSwitchChild, "the root structure must be switched");
        Assert.assertEquals(root.getKind(), 55,
                "a field read after the @Inject declaration must keep its stream value across the switch");
        Assert.assertEquals(root.getPayload(), 77);
        Assert.assertEquals(((RootSwitchChild) root).getTail(), 66);
    }

    @Test
    public void testInjectedValueStillReachesTheInheritor() throws Exception {
        // the inheritor itself is still injected after construction: it declares a
        // non-ordered 'tag' property that is not part of the stream
        InjectOuter outer = (InjectOuter) new InputStreamLoader(
                new ByteArrayInputStream(nestedStream()), new InjectOuter()).load();
        SwitchInnerChild child = (SwitchInnerChild) outer.getSwitched();
        Assert.assertEquals(child.getTag(), 42,
                "the inheritor must still receive the injected variables at creation");
        Assert.assertEquals(child.getWidth(), 99, "...while its own ordered field keeps the stream value");
    }

    @Test
    public void testLoadedGraphDumpsBackTheStreamValues() throws Exception {
        new ValidatorImpl().validate(InjectOuter.class);
        InjectOuter outer = (InjectOuter) new InputStreamLoader(
                new ByteArrayInputStream(nestedStream()), new InjectOuter()).load();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new OutputStreamBuilder(out).dump(outer);
        ByteBuffer back = ByteBuffer.wrap(out.toByteArray());
        Assert.assertEquals(back.getInt(), 10, "width");
        Assert.assertEquals(back.getInt(), 42, "tag");
        Assert.assertEquals(back.getInt(), 99, "plain.width");
        Assert.assertEquals(back.getInt(), 99, "switched.width must be dumped with the stream value");
        Assert.assertEquals(back.getInt(), 7, "switched.extra");
        Assert.assertFalse(back.hasRemaining(), "nothing else must be written");
    }

    public static class InjectOuter {
        @FieldOrder(index = 1)
        private int width;
        @FieldOrder(index = 2)
        private int tag;
        @FieldOrder(index = 3)
        @Inject(fieldName = "width")
        private PlainInner plain;
        @FieldOrder(index = 4)
        @Inject(fieldName = "width")
        @Inject(fieldName = "tag")
        private SwitchInner switched;

        public int getWidth() {
            return width;
        }

        public void setWidth(int width) {
            this.width = width;
        }

        public int getTag() {
            return tag;
        }

        public void setTag(int tag) {
            this.tag = tag;
        }

        public PlainInner getPlain() {
            return plain;
        }

        public void setPlain(PlainInner plain) {
            this.plain = plain;
        }

        public SwitchInner getSwitched() {
            return switched;
        }

        public void setSwitched(SwitchInner switched) {
            this.switched = switched;
        }
    }

    public static class ListOuter {
        @FieldOrder(index = 1)
        private int width;
        @FieldOrder(index = 2)
        @Inject(fieldName = "width")
        @annotate4j.core.bin.annotation.ContainerSize(value = 2)
        private List<SwitchInner> items = new ArrayList<SwitchInner>();

        public int getWidth() {
            return width;
        }

        public void setWidth(int width) {
            this.width = width;
        }

        public List<SwitchInner> getItems() {
            return items;
        }
    }

    /** The control: not switchable, so the stream value was never overwritten. */
    public static class PlainInner {
        @FieldOrder(index = 1)
        private int width;

        public int getWidth() {
            return width;
        }

        public void setWidth(int width) {
            this.width = width;
        }
    }

    /** Switchable, with an own ordered field named like the injected variable. */
    public static class SwitchInner implements HasSubclass<SwitchInner> {
        @FieldOrder(index = 1)
        private int width;

        public int getWidth() {
            return width;
        }

        public void setWidth(int width) {
            this.width = width;
        }

        public Class<? extends SwitchInner> getSubclass() {
            return SwitchInnerChild.class;
        }

        public Collection<Class<? extends SwitchInner>> getSubclasses() {
            return List.of(SwitchInnerChild.class);
        }
    }

    public static class SwitchInnerChild extends SwitchInner {
        @FieldOrder(index = 2)
        private int extra;
        /** not an ordered field: only ever set by the injection */
        private int tag;

        public int getExtra() {
            return extra;
        }

        public void setExtra(int extra) {
            this.extra = extra;
        }

        public int getTag() {
            return tag;
        }

        public void setTag(int tag) {
            this.tag = tag;
        }
    }

    /** A switchable ROOT whose @Inject names a field that is read later. */
    public static class RootSwitch implements HasSubclass<RootSwitch> {
        @FieldOrder(index = 1)
        private int payload;
        @FieldOrder(index = 2)
        @Inject(fieldName = "kind")
        private PlainInner marker;
        @FieldOrder(index = 3)
        private int kind;

        public int getPayload() {
            return payload;
        }

        public void setPayload(int payload) {
            this.payload = payload;
        }

        public PlainInner getMarker() {
            return marker;
        }

        public void setMarker(PlainInner marker) {
            this.marker = marker;
        }

        public int getKind() {
            return kind;
        }

        public void setKind(int kind) {
            this.kind = kind;
        }

        public Class<? extends RootSwitch> getSubclass() {
            return RootSwitchChild.class;
        }

        public Collection<Class<? extends RootSwitch>> getSubclasses() {
            return List.of(RootSwitchChild.class);
        }
    }

    public static class RootSwitchChild extends RootSwitch {
        @FieldOrder(index = 4)
        private int tail;

        public int getTail() {
            return tail;
        }

        public void setTail(int tail) {
            this.tail = tail;
        }
    }
}
