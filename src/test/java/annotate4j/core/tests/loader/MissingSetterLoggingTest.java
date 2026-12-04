package annotate4j.core.tests.loader;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/**
 * Issue 12: {@code InputStreamLoader.readField} looked up the field setter
 * with an empty {@code catch (NoSuchMethodException)} — a missing setter was
 * tolerated silently. A missing setter is legal for containers that already
 * hold data (the loader fills the existing {@code List}/{@code Map} in place
 * and never calls a setter), so the lookup failure must not abort the load,
 * but it must not be silent either: it is logged at {@code FINE}.
 *
 * @author Eugene Savin
 */
public class MissingSetterLoggingTest {

    @Test
    public void testMissingSetterIsLoggedAtFineAndLoadContinues() throws Exception {
        Logger logger = Logger.getLogger(InputStreamLoader.class.getName());
        Level previousLevel = logger.getLevel();
        List<LogRecord> records = new ArrayList<>();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                records.add(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        handler.setLevel(Level.FINE);
        logger.addHandler(handler);
        logger.setLevel(Level.FINE);
        try {
            // one null-terminated string, read into the pre-initialized list
            byte[] data = "hello\0".getBytes(StandardCharsets.ISO_8859_1);
            StructureWithPreinitializedList structure = new StructureWithPreinitializedList();
            Object result = new InputStreamLoader(new ByteArrayInputStream(data), structure).load();

            Assert.assertSame(result, structure);
            Assert.assertEquals(structure.getItems(), List.of("hello"),
                    "the pre-initialized container must be filled even though the field has no setter");

            boolean logged = false;
            for (LogRecord record : records) {
                if (record.getLevel().intValue() <= Level.FINE.intValue()
                        && record.getMessage() != null && record.getMessage().contains("items")) {
                    logged = true;
                }
            }
            Assert.assertTrue(logged, "the missing setter of field 'items' must be logged at FINE "
                    + "(issue 12: the empty catch swallowed the NoSuchMethodException silently)");
        } finally {
            logger.removeHandler(handler);
            logger.setLevel(previousLevel);
        }
    }

    public static class StructureWithPreinitializedList {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private List<String> items = new ArrayList<>();

        public List<String> getItems() {
            return items;
        }
        // no setter: legal for a pre-initialized container — the loader fills it in place
    }
}
