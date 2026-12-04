package annotate4j.core.tests.validation;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.validation.ValidatorImpl;
import org.testng.annotations.Test;

import java.util.Map;

/**
 * The loader supports Map fields (see issue 03), so the validator must accept a Map field
 * with an ordinary JavaBean setter; key and value types are checked instead of recursing
 * into the Map interface.
 *
 * @author Eugene Savin
 */
public class MapValidationTest {

    @Test
    public void testMapFieldWithRegularSetterIsAccepted() throws Exception {
        new ValidatorImpl().validate(MapStruct.class);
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
}
