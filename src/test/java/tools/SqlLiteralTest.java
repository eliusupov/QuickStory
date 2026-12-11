package tools;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SqlLiteralTest {
    /** With rewriteBatchedStatements a batch is joined with ';', so a statement ending in ';' becomes an empty statement and a syntax error. */
    private static final Pattern TRAILING = Pattern.compile("\"(?:INSERT|UPDATE|DELETE|REPLACE|SELECT)[^\"\\n]*;\\s*\"|\\b(?:INSERT|UPDATE|DELETE|REPLACE|SELECT)\\b[^\"]*;\\s*\"\"\"");

    @Test
    void noSqlLiteralEndsInASemicolon() throws IOException {
        List<String> bad;
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            bad = files.filter(f -> f.toString().endsWith(".java")).filter(f -> {
                try {
                    return TRAILING.matcher(Files.readString(f)).find();
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            }).map(Path::toString).toList();
        }
        assertEquals(List.of(), bad);
    }
}
