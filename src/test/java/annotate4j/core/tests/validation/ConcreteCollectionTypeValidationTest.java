package annotate4j.core.tests.validation;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.validation.ValidatorImpl;
import annotate4j.core.validation.exceptions.UnsupportedTypeException;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;

/**
 * Regression tests for issue 05: the validators used {@code List/Map.class.isAssignableFrom(type)},
 * so a field declared with a concrete container type ({@code ArrayList}, {@code LinkedList},
 * {@code HashMap} or a user subtype) passed validation, while the loader and the dumper
 * dispatch on the exact {@code List.class}/{@code Map.class} and silently read/wrote such a
 * field as a nested structure of zero bytes. The contract is now uniform: the declared type
 * of a container field must be exactly {@code java.util.List} or {@code java.util.Map};
 * every concrete container subtype is rejected with {@code UnsupportedTypeException} naming
 * the declaring class, the field and the unsupported type.
 *
 * @author Eugene Savin
 */
public class ConcreteCollectionTypeValidationTest {

    @Test
    public void testArrayListFieldIsRejected() throws Exception {
        expectUnsupportedContainerType(ArrayListStruct.class, "items", ArrayList.class.getName());
    }

    @Test
    public void testLinkedListFieldIsRejected() throws Exception {
        expectUnsupportedContainerType(LinkedListStruct.class, "items", LinkedList.class.getName());
    }

    @Test
    public void testHashMapFieldIsRejected() throws Exception {
        expectUnsupportedContainerType(HashMapStruct.class, "map", HashMap.class.getName());
    }

    @Test
    public void testUserListSubtypeFieldIsRejected() throws Exception {
        expectUnsupportedContainerType(UserListSubtypeStruct.class, "items", IntList.class.getName());
    }

    @Test
    public void testUserMapSubtypeFieldIsRejected() throws Exception {
        expectUnsupportedContainerType(UserMapSubtypeStruct.class, "map", StringIntMap.class.getName());
    }

    @Test
    public void testExactListFieldIsStillAccepted() throws Exception {
        // the positive control of the contract: the declared type List itself stays supported
        new ValidatorImpl().validate(ExactListStruct.class);
    }

    @Test
    public void testExactMapFieldIsStillAccepted() throws Exception {
        // the positive control of the contract: the declared type Map itself stays supported
        new ValidatorImpl().validate(ExactMapStruct.class);
    }

    /**
     * Asserts the observable contract of issue 05: validation of {@code clazz} fails with an
     * {@code UnsupportedTypeException} that names the declaring structure, the container field
     * and its concrete (unsupported) type — not some unrelated internal failure.
     */
    private static void expectUnsupportedContainerType(Class<?> clazz, String fieldName, String typeName) throws Exception {
        try {
            new ValidatorImpl().validate(clazz);
            Assert.fail("Expected UnsupportedTypeException for the " + typeName
                    + " field '" + fieldName + "' of " + clazz.getName());
        } catch (UnsupportedTypeException e) {
            Assert.assertEquals(e.getClassName(), clazz.getName(),
                    "the exception must name the structure declaring the concrete container field");
            Assert.assertEquals(e.getFieldName(), fieldName,
                    "the exception must name the concrete container field");
            Assert.assertEquals(e.getTypeName(), typeName,
                    "the exception must name the unsupported concrete container type");
        }
    }

    public static class ArrayListStruct {
        @FieldOrder(index = 1)
        @ContainerSize(1)
        private ArrayList<Integer> items;

        public ArrayList<Integer> getItems() {
            return items;
        }

        public void setItems(ArrayList<Integer> items) {
            this.items = items;
        }
    }

    public static class LinkedListStruct {
        @FieldOrder(index = 1)
        @ContainerSize(1)
        private LinkedList<Integer> items;

        public LinkedList<Integer> getItems() {
            return items;
        }

        public void setItems(LinkedList<Integer> items) {
            this.items = items;
        }
    }

    public static class HashMapStruct {
        @FieldOrder(index = 1)
        @ContainerSize(1)
        private HashMap<String, Integer> map;

        public HashMap<String, Integer> getMap() {
            return map;
        }

        public void setMap(HashMap<String, Integer> map) {
            this.map = map;
        }
    }

    public static class IntList extends ArrayList<Integer> {
    }

    public static class UserListSubtypeStruct {
        @FieldOrder(index = 1)
        @ContainerSize(1)
        private IntList items;

        public IntList getItems() {
            return items;
        }

        public void setItems(IntList items) {
            this.items = items;
        }
    }

    public static class StringIntMap extends HashMap<String, Integer> {
    }

    public static class UserMapSubtypeStruct {
        @FieldOrder(index = 1)
        @ContainerSize(1)
        private StringIntMap map;

        public StringIntMap getMap() {
            return map;
        }

        public void setMap(StringIntMap map) {
            this.map = map;
        }
    }

    public static class ExactListStruct {
        @FieldOrder(index = 1)
        @ContainerSize(1)
        private List<Integer> items;

        public List<Integer> getItems() {
            return items;
        }

        public void setItems(List<Integer> items) {
            this.items = items;
        }
    }

    public static class ExactMapStruct {
        @FieldOrder(index = 1)
        @ContainerSize(1)
        private Map<String, Integer> map;

        public Map<String, Integer> getMap() {
            return map;
        }

        public void setMap(Map<String, Integer> map) {
            this.map = map;
        }
    }
}
