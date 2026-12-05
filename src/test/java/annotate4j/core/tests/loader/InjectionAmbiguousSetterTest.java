package annotate4j.core.tests.loader;

import annotate4j.core.bin.exceptions.ResolveException;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.Serializable;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;

/**
 * Issue 27: the setter chosen by {@code InputStreamLoader.injectVariable} was
 * nondeterministic when several one-argument setters with the same name accepted the
 * injected value but none of them was the most specific: the first candidate returned by
 * {@code Class.getMethods()} won, and that order is not a contract. On another JDK (or
 * after another compilation) a different overload could be invoked for the same input.
 *
 * <p>The contract pinned here:
 * <ol>
 * <li>an exact parameter-type match still wins over every assignable overload;</li>
 * <li>a single most-specific assignable overload is still selected;</li>
 * <li>primitive parameters still match their boxed values;</li>
 * <li>collection values still match a {@code setX(List)} setter;</li>
 * <li>when the remaining most-specific candidates are incomparable
 * (e.g. {@code Serializable} vs {@code Comparable} for a {@code String} value) the
 * injection fails deterministically with a {@code ResolveException} naming the field and
 * listing the ambiguous signatures — never an arbitrary overload.</li>
 * </ol>
 *
 * @author Eugene Savin
 */
public class InjectionAmbiguousSetterTest {

    @Test
    public void testIncomparableOverloadsRaiseResolveException() {
        Map<String, Object> injectedVariable = new HashMap<>();
        injectedVariable.put("value", "a string is both Serializable and Comparable");

        AmbiguousTarget target = new AmbiguousTarget();
        try {
            InputStreamLoader.injectVariable(target, injectedVariable);
            Assert.fail("Expected ResolveException: setValue(Serializable) and "
                    + "setValue(Comparable) both accept a String and neither is more "
                    + "specific, so the choice between them is nondeterministic "
                    + "(Class.getMethods() order is not a contract) — the injection must "
                    + "fail instead of calling an arbitrary overload (issue 27)");
        } catch (ResolveException e) {
            String message = e.getMessage();
            Assert.assertNotNull(message, "the ResolveException must carry a message");
            Assert.assertTrue(message.contains("value"),
                    "the message must name the injected field, got: " + message);
            Assert.assertTrue(message.contains(Serializable.class.getName()),
                    "the message must list the Serializable overload, got: " + message);
            Assert.assertTrue(message.contains(Comparable.class.getName()),
                    "the message must list the Comparable overload, got: " + message);
        }
        Assert.assertNull(target.getChosen(),
                "no setter may be invoked when the choice is ambiguous");
    }

    @Test
    public void testAmbiguityFailureIsStableAcrossRepeatedCalls() {
        // the whole point of issue 27: the outcome must not depend on the order in which
        // the JDK reports the methods — repeated resolutions of the same input must give
        // the same observable result every time
        String previousMessage = null;
        for (int i = 0; i < 10; i++) {
            Map<String, Object> injectedVariable = new HashMap<>();
            injectedVariable.put("value", "stable");
            try {
                InputStreamLoader.injectVariable(new AmbiguousTarget(), injectedVariable);
                Assert.fail("Expected ResolveException on run " + i + ": the ambiguity of "
                        + "setValue(Serializable) vs setValue(Comparable) must fail "
                        + "deterministically (issue 27)");
            } catch (ResolveException e) {
                if (previousMessage != null) {
                    Assert.assertEquals(e.getMessage(), previousMessage,
                            "the ambiguity error must be identical on every run");
                }
                previousMessage = e.getMessage();
            }
        }
    }

    @Test
    public void testExactMatchWinsOverAmbiguousOverloads() throws Exception {
        // an exact parameter-type match is unambiguous by definition and must be kept
        // even when other assignable overloads are incomparable between themselves
        Map<String, Object> injectedVariable = new HashMap<>();
        String value = "exact";
        injectedVariable.put("value", value);

        ExactMatchTarget target = new ExactMatchTarget();
        InputStreamLoader.injectVariable(target, injectedVariable);

        Assert.assertSame(target.getValue(), value,
                "the exact setValue(String) must win over the assignable "
                        + "setValue(Serializable)/setValue(Comparable) overloads");
    }

    @Test
    public void testSingleMostSpecificOverloadIsSelected() throws Exception {
        // two assignable candidates, but one (Serializable) is strictly more specific
        // than the other (Object): the most specific one must win, as before
        Map<String, Object> injectedVariable = new HashMap<>();
        String value = "specific";
        injectedVariable.put("value", value);

        MostSpecificTarget target = new MostSpecificTarget();
        InputStreamLoader.injectVariable(target, injectedVariable);

        Assert.assertSame(target.getSpecific(), value,
                "setValue(Serializable) is strictly more specific than setValue(Object) "
                        + "and must be selected");
        Assert.assertNull(target.getGeneric(),
                "setValue(Object) must not be called when a more specific overload exists");
    }

    @Test
    public void testPrimitiveBoxedSetterStillMatches() throws Exception {
        Map<String, Object> injectedVariable = new HashMap<>();
        injectedVariable.put("count", Integer.valueOf(42));

        PrimitiveTarget target = new PrimitiveTarget();
        InputStreamLoader.injectVariable(target, injectedVariable);

        Assert.assertEquals(target.getCount(), 42,
                "a setCount(int) setter must keep accepting a boxed Integer value");
    }

    @Test
    public void testCollectionAssignabilityStillMatches() throws Exception {
        Map<String, Object> injectedVariable = new HashMap<>();
        LinkedList<String> value = new LinkedList<>(List.of("a"));
        injectedVariable.put("items", value);

        ListTarget target = new ListTarget();
        InputStreamLoader.injectVariable(target, injectedVariable);

        Assert.assertSame(target.getItems(), value,
                "a setItems(List) setter must keep accepting any List implementation");
    }

    public static class AmbiguousTarget {
        private Object chosen;

        public Object getChosen() {
            return chosen;
        }

        public void setValue(Serializable value) {
            chosen = value;
        }

        public void setValue(Comparable<?> value) {
            chosen = value;
        }
    }

    public static class ExactMatchTarget {
        private Object value;

        public Object getValue() {
            return value;
        }

        public void setValue(Serializable value) {
            this.value = "serializable:" + value;
        }

        public void setValue(Comparable<?> value) {
            this.value = "comparable:" + value;
        }

        public void setValue(String value) {
            this.value = value;
        }
    }

    public static class MostSpecificTarget {
        private Object generic;
        private Object specific;

        public Object getGeneric() {
            return generic;
        }

        public Object getSpecific() {
            return specific;
        }

        public void setValue(Object value) {
            generic = value;
        }

        public void setValue(Serializable value) {
            specific = value;
        }
    }

    public static class PrimitiveTarget {
        private int count;

        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }
    }

    public static class ListTarget {
        private List<String> items;

        public List<String> getItems() {
            return items;
        }

        public void setItems(List<String> items) {
            this.items = items;
        }
    }
}
