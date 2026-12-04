package annotate4j.core.tests.utils;

import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.loader.InputStreamLoader;
import annotate4j.core.bin.utils.ReflectionHelper;
import org.testng.Assert;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.util.Locale;

/**
 * Issue 16: {@code ReflectionHelper.firstCharToUpper} used {@code String.toUpperCase()}
 * without a locale, so in the Turkish locale ({@code tr-TR}) {@code 'i'} upper-cased to
 * {@code 'İ'} (U+0130): a field named {@code index} produced the getter name
 * {@code getİndex}, the setter lookup failed with {@code NoSuchMethodException} and the
 * field was not read. Case conversion must use {@code Locale.ROOT}.
 *
 * @author Eugene Savin
 */
public class FirstCharToUpperTest {

    private Locale originalLocale;

    @BeforeMethod
    public void switchToTurkishLocale() {
        originalLocale = Locale.getDefault();
        Locale.setDefault(new Locale("tr", "TR"));
    }

    @AfterMethod
    public void restoreLocale() {
        Locale.setDefault(originalLocale);
    }

    @Test
    public void testFirstCharToUpperIsLocaleIndependent() {
        Assert.assertEquals(ReflectionHelper.firstCharToUpper("index"), "Index",
                "in the Turkish locale 'i' must upper-case to 'I', not 'İ' (issue 16)");
    }

    @Test
    public void testGetterAndSetterNamesAreLocaleIndependent() {
        Assert.assertEquals(ReflectionHelper.getGetterName("index"), "getIndex",
                "the getter name must not depend on the default locale (issue 16)");
        Assert.assertEquals(ReflectionHelper.getSetterName("index"), "setIndex",
                "the setter name must not depend on the default locale (issue 16)");
    }

    @Test
    public void testStructureWithIndexFieldLoadsInTurkishLocale() throws Exception {
        // stream: int 42 (big-endian)
        byte[] data = {0, 0, 0, 42};
        Object result = new InputStreamLoader(new ByteArrayInputStream(data), new IndexStruct()).load();
        Assert.assertEquals(((IndexStruct) result).getIndex(), 42,
                "a field named 'index' must be read in the Turkish locale: the setter lookup "
                        + "must derive 'setIndex', not 'setİndex' (issue 16)");
    }

    @Test
    public void testNullAndEmptyInputStayEmpty() {
        Assert.assertEquals(ReflectionHelper.firstCharToUpper(null), "",
                "null input must keep returning an empty string");
        Assert.assertEquals(ReflectionHelper.firstCharToUpper(""), "",
                "empty input must keep returning an empty string");
    }

    public static class IndexStruct {
        @FieldOrder(index = 1)
        private int index;

        public int getIndex() {
            return index;
        }

        public void setIndex(int index) {
            this.index = index;
        }
    }
}
