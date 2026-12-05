package annotate4j.core.validation;

import annotate4j.core.validation.exceptions.ValidationException;

/**
 * @author Eugene Savin
 */
public class ValidatorImpl implements Validator {

    @Override
    public void validate(Class clazz) throws ValidationException {
        // validate() keeps the strictest, load-oriented contract (issue 21)
        validateForLoad(clazz);
    }

    @Override
    public void validateForLoad(Class clazz) throws ValidationException {
        new SupportedTypeValidator(true).validate(clazz);
        new DuplicateFieldOrderIndexValidator().validate(clazz);
        new OrderedFieldValidator().validate(clazz);
        // an until-EOF container that is not the last thing on the stream can be written
        // but never read back: rejected for load and dump alike
        new UntilEofPlacementValidator().validate(clazz);
    }

    @Override
    public void validateForDump(Class clazz) throws ValidationException {
        // the dumper writes from an existing instance and never instantiates nested
        // types, so the no-arg constructor check (issue 21) does not apply
        new SupportedTypeValidator(false).validate(clazz);
        new DuplicateFieldOrderIndexValidator().validate(clazz);
        new OrderedFieldValidator().validate(clazz);
        new UntilEofPlacementValidator().validate(clazz);
    }
}
