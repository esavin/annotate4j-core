package annotate4j.core.bin.utils;

import annotate4j.core.bin.exceptions.CastException;
import annotate4j.core.bin.exceptions.ClassesNotInSameHierarchyException;
import annotate4j.core.bin.exceptions.FieldReadException;

/**
 * Helper class to cast parent object to inheritor
 *
 * @author Eugene Savin
 */
public interface CastHelper {
    /**
     * Copy all fields value from parent object to inheritor
     *
     * @param parent    parent object
     * @param inheritor inherit object
     * @return inheritor type instance
     * @throws ClassesNotInSameHierarchyException
     *          if the objects not in same hierarchy
     * @throws CastException
     *          if a field value can not be copied to the inheritor
     */
    public Object cast(Object parent, Object inheritor) throws FieldReadException;
}
