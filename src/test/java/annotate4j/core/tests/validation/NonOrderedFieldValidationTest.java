package annotate4j.core.tests.validation;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.dump.OutputStreamBuilder;
import annotate4j.core.bin.loader.InputStreamLoader;
import annotate4j.core.validation.ValidatorImpl;
import annotate4j.core.validation.exceptions.GetterNotFoundException;
import annotate4j.core.validation.exceptions.UnsupportedTypeException;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

/**
 * Only the {@code @FieldOrder} fields - the fields the loader reads and the dumper writes
 * ({@code FieldsBuilder.buildFields}) - are walked by {@code TypeGraphWalker}. A structure
 * class is free to carry any other field: a logger, a timestamp, a transient helper.
 * Before this contract {@code TypeGraphWalker.walk} and the visitor of
 * {@code OrderedFieldValidator} looked at EVERY declared field, so a helper field of a common
 * JDK type (a {@code Logger}, a {@code Date}, a {@code Throwable}, a {@code Boolean}, a
 * {@code HashMap}) made the validation fail with an {@code UnsupportedTypeException} naming
 * a JDK internal member (e.g. "... for field declaredAnnotations in class
 * java.lang.reflect.Parameter"), and the failure depended on the JDK version.
 *
 * @author Eugene Savin
 */
public class NonOrderedFieldValidationTest {

    @Test
    public void testJdkTypedHelperFieldsDoNotFailValidation() throws Exception {
        ValidatorImpl validator = new ValidatorImpl();
        validator.validate(StructureWithHelpers.class);
        validator.validateForLoad(StructureWithHelpers.class);
        validator.validateForDump(StructureWithHelpers.class);
    }

    @Test
    public void testHelperFieldsDoNotAffectTheRoundTrip() throws Exception {
        StructureWithHelpers structure = new StructureWithHelpers();
        structure.setCount(2);
        structure.getValues().addAll(List.of(7, 9));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new OutputStreamBuilder(out).dump(structure);

        StructureWithHelpers loaded = (StructureWithHelpers) new InputStreamLoader(
                new ByteArrayInputStream(out.toByteArray()), new StructureWithHelpers()).load();
        Assert.assertEquals(loaded.getCount(), 2, "the ordered fields must round-trip");
        Assert.assertEquals(loaded.getValues(), List.of(7, 9), "the ordered fields must round-trip");
    }

    @Test
    public void testTypeBehindANonOrderedFieldIsNotValidated() throws Exception {
        // BrokenStructure is invalid as a structure (a getter is missing and an ordered
        // field has an unsupported container type), but it is only the type of a helper
        // field: the loader and the dumper never touch that field, so its type is not walked
        // into and the structure passes
        new ValidatorImpl().validate(StructureWithBrokenHelper.class);
    }

    @Test
    public void testDocumentedContractForNonOrderedContainerFieldsIsKept() throws Exception {
        // the pre-existing, documented contract is deliberately unchanged by this fix: a
        // non-ordered field whose declared type is a non-List collection or a non-Map map
        // subtype is still rejected (OrderedFieldValidatorTest), only the walk into the
        // type of a non-ordered field is gone
        expectUnsupported(NonOrderedHashMap.class, "cache", HashMap.class.getName());
    }

    @Test
    public void testHelperFieldOfANestedStructureIsIgnoredToo() throws Exception {
        // the nested structure is reachable through ordered fields (a List, a Map, an array)
        // and carries helper fields itself: it is validated as a structure, its helpers are not
        new ValidatorImpl().validate(ParentOfHelperStructures.class);
    }

    @Test
    public void testNestedStructureBehindAContainerIsStillValidated() throws Exception {
        // the positive control: the walk still descends into the ordered fields, so an
        // unsupported ordered field of a nested structure is still rejected wherever the
        // structure is reached - through a List, a Map and an array
        // (the exception names the unsupported field itself - "items" of the nested class)
        expectUnsupported(ParentOfArrayListElements.class, "items", ArrayList.class.getName());
        expectUnsupported(ParentOfArrayListMapValues.class, "items", ArrayList.class.getName());
        expectUnsupported(ParentOfArrayListArrayElements.class, "items", ArrayList.class.getName());
    }

    @Test
    public void testOrderedHelperTypeIsStillRejected() throws Exception {
        // the positive control of the visitor: the very same types are still rejected when
        // they are the declared type of an ORDERED field
        expectUnsupported(OrderedHashMap.class, "cache", HashMap.class.getName());
        try {
            new ValidatorImpl().validate(OrderedDate.class);
            Assert.fail("an ordered java.util.Date field must stay unsupported");
        } catch (UnsupportedTypeException e) {
            Assert.assertEquals(e.getFieldName(), "when");
        }
    }

    private static void expectUnsupported(Class structure, String fieldName, String typeName)
            throws Exception {
        try {
            new ValidatorImpl().validate(structure);
            Assert.fail("field '" + fieldName + "' of " + structure.getName()
                    + " must be rejected with UnsupportedTypeException");
        } catch (UnsupportedTypeException e) {
            Assert.assertEquals(e.getFieldName(), fieldName, "the exception must name the field");
            Assert.assertEquals(e.getTypeName(), typeName, "the exception must name the type");
        }
    }

    /** A structure carrying helper fields of the JDK types that used to break the validation. */
    public static class StructureWithHelpers {
        private static final Logger LOG = Logger.getLogger(StructureWithHelpers.class.getName());
        private static final long serialVersionUID = 1L;
        @FieldOrder(index = 1)
        private int count;
        private final Date createdAt = new Date();
        private Throwable failure;
        private Boolean flag;
        private final Map<String, String> cache = new HashMap<String, String>();
        private transient Object helper;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private List<Integer> values = new ArrayList<Integer>();

        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }

        public List<Integer> getValues() {
            return values;
        }
    }

    /** Invalid as a structure, but only used as the type of a non-ordered helper field. */
    public static class BrokenStructure {
        @FieldOrder(index = 1)
        private int withoutGetter;
        @FieldOrder(index = 2)
        private ArrayList<String> items;

        public void setWithoutGetter(int withoutGetter) {
            this.withoutGetter = withoutGetter;
        }

        public ArrayList<String> getItems() {
            return items;
        }

        public void setItems(ArrayList<String> items) {
            this.items = items;
        }
    }

    public static class StructureWithBrokenHelper {
        @FieldOrder(index = 1)
        private int count;
        private BrokenStructure helper;

        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }
    }

    /** A valid nested structure with helper fields, reached through a List, a Map and an array. */
    public static class HelperStructure {
        private static final Logger LOG = Logger.getLogger(HelperStructure.class.getName());
        private final Date when = new Date();
        @FieldOrder(index = 1)
        private int value;

        public int getValue() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }
    }

    public static class ParentOfHelperStructures {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private List<HelperStructure> items = new ArrayList<HelperStructure>();
        @FieldOrder(index = 2)
        @ContainerSize(value = 1)
        private Map<String, HelperStructure> table = new HashMap<String, HelperStructure>();
        @FieldOrder(index = 3)
        @ContainerSize(value = 1)
        private HelperStructure[] array;

        public List<HelperStructure> getItems() {
            return items;
        }

        public Map<String, HelperStructure> getTable() {
            return table;
        }

        public HelperStructure[] getArray() {
            return array;
        }

        public void setArray(HelperStructure[] array) {
            this.array = array;
        }
    }

    public static class ArrayListElement {
        @FieldOrder(index = 1)
        private ArrayList<String> items;

        public ArrayList<String> getItems() {
            return items;
        }

        public void setItems(ArrayList<String> items) {
            this.items = items;
        }
    }

    public static class ParentOfArrayListElements {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private List<ArrayListElement> items = new ArrayList<ArrayListElement>();

        public List<ArrayListElement> getItems() {
            return items;
        }
    }

    public static class ParentOfArrayListMapValues {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private Map<String, ArrayListElement> table = new HashMap<String, ArrayListElement>();

        public Map<String, ArrayListElement> getTable() {
            return table;
        }
    }

    public static class ParentOfArrayListArrayElements {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private ArrayListElement[] array;

        public ArrayListElement[] getArray() {
            return array;
        }

        public void setArray(ArrayListElement[] array) {
            this.array = array;
        }
    }

    public static class NonOrderedHashMap {
        @FieldOrder(index = 1)
        private int count;
        private HashMap<String, String> cache = new HashMap<String, String>();

        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }
    }

    public static class OrderedHashMap {
        @FieldOrder(index = 1)
        private HashMap<String, String> cache = new HashMap<String, String>();

        public HashMap<String, String> getCache() {
            return cache;
        }

        public void setCache(HashMap<String, String> cache) {
            this.cache = cache;
        }
    }

    public static class OrderedDate {
        @FieldOrder(index = 1)
        private Date when = new Date();

        public Date getWhen() {
            return when;
        }

        public void setWhen(Date when) {
            this.when = when;
        }
    }

    /** A missing getter of an ordered field is still reported (the accessor checks are intact). */
    public static class MissingGetterStructure {
        @FieldOrder(index = 1)
        private int value;

        public void setValue(int value) {
            this.value = value;
        }
    }

    @Test
    public void testAccessorChecksAreIntact() throws Exception {
        try {
            new ValidatorImpl().validate(MissingGetterStructure.class);
            Assert.fail("a missing getter must still fail the validation");
        } catch (GetterNotFoundException e) {
            Assert.assertEquals(e.getField().getName(), "value");
        }
    }
}
