package annotate4j.core.tests.validation.data.container;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.tests.utils.CauseException;
import annotate4j.core.validation.exceptions.WrongContainerSizeTypeException;

import java.util.List;

/**
 * @author Eugene Savin
 */
@CauseException(exception = WrongContainerSizeTypeException.class)
public class WrongContainerSizeFieldType {

    // the counter field of the list below: a String is not a Number, so the container
    // size field type is wrong. (Before issue 02 this field was of the structure's own
    // type; a mandatory self-reference is now rejected by the validator first, which
    // would mask the defect this fixture exists for.)
    @FieldOrder(index = 1)
    private String field1;

    @ContainerSize(fieldName = "field1")
    @FieldOrder(index = 2)
    private List<Integer> list;


    public String getField1() {
        return field1;
    }

    public void setField1(String field1) {
        this.field1 = field1;
    }

    public List<Integer> getList() {
        return list;
    }

    public void setList(List<Integer> list) {
        this.list = list;
    }
}
