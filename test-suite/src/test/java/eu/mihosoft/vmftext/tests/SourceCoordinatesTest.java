/*
 * Copyright 2017-2018 Michael Hoffer <info@michaelhoffer.de>. All rights reserved.
 * Copyright 2017-2018 Goethe Center for Scientific Computing, University Frankfurt. All rights reserved.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * If you use this software for scientific research then please cite the following publication(s):
 *
 * M. Hoffer, C. Poliwoda, & G. Wittum. (2013). Visual reflection library:
 * a framework for declarative GUI programming on the Java platform.
 * Computing and Visualization in Science, 2013, 16(4),
 * 181–192. http://doi.org/10.1007/s00791-014-0230-y
 */
package eu.mihosoft.vmftext.tests;

import eu.mihosoft.vmftext.tests.java24.TextBlockLiteral;
import eu.mihosoft.vmftext.tests.java24.parser.Java24ModelParser;
import eu.mihosoft.vmftext.tests.json.NumberValue;
import eu.mihosoft.vmftext.tests.json.StringValue;
import eu.mihosoft.vmftext.tests.json.parser.JSONModelParser;
import eu.mihosoft.vmftext.tests.skiplex.parser.SkipLexModelParser;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

/** Framework-free version of the UTF-16 conversion in LSP_INTEGRATION.md. */
public class SourceCoordinatesTest {
    private static final class Position {
        final int line;
        final int character;

        Position(int line, int character) {
            this.line = line;
            this.character = character;
        }

        int offset(String source) {
            int from = 0;
            for (int i = 0; i < line; i++) {
                from = source.indexOf('\n', from) + 1;
            }
            return from + character;
        }
    }

    private static Position position(String text, int codePointIndex) {
        int offset = text.offsetByCodePoints(0, codePointIndex);
        int line = 0;
        int lineStart = 0;
        for (int i = 0; i < offset; i++) {
            if (text.charAt(i) == '\n') {
                line++;
                lineStart = i + 1;
            }
        }
        return new Position(line, offset - lineStart);
    }

    private static String selection(String source, int index, int length) {
        return source.substring(position(source, index).offset(source),
                position(source, index + length).offset(source));
    }

    @Test
    public void supplementaryCharactersBeforeAndInsideSelections() {
        var parser = new JSONModelParser();
        String input = "[\"\uD83E\uDD5D\", 123]";
        var model = parser.parse(input);
        var number = model.vmf().content().stream(NumberValue.class).findFirst().orElseThrow().getCodeRange();
        assertEquals(6, number.getStart().getCharPosInLine());
        assertEquals(8, number.getStop().getCharPosInLine());
        assertEquals(7, position(input, number.getStart().getIndex()).character);
        assertEquals(10, position(input, number.getStop().getIndex() + 1).character);
        assertEquals("123", selection(input, number.getStart().getIndex(), number.getLength()));
        var string = model.vmf().content().stream(StringValue.class).findFirst().orElseThrow().getCodeRange();
        assertEquals("\"\uD83E\uDD5D\"", selection(input, string.getStart().getIndex(), string.getLength()));
        var digit = parser.parse("[1]").vmf().content().stream(NumberValue.class)
                .findFirst().orElseThrow().getCodeRange();
        assertEquals("1", selection("[1]", digit.getStart().getIndex(), digit.getLength()));
    }

    @Test
    public void textBlockEndsAtTheClosingDelimiter() throws Exception {
        String sample = Files.readString(Path.of("../examples/java24-roundtrip/sample/Shapes.java"));
        for (String newline : new String[] { "\n", "\r\n" }) {
            String source = sample.replace("\r\n", "\n").replace("\n", newline);
            var model = new Java24ModelParser().parse(source);
            var range = model.vmf().content().stream(TextBlockLiteral.class)
                    .findFirst().orElseThrow().getCodeRange();
            assertEquals(29, range.getStart().getLine());
            assertEquals(31, range.getStop().getLine());
            assertEquals(22, range.getStop().getCharPosInLine());
            int start = source.indexOf("\"\"\"");
            int end = source.indexOf("\"\"\"", start + 3) + 3;
            assertEquals(source.substring(start, end), selection(source, range.getStart().getIndex(), range.getLength()));
        }
    }

    @Test
    public void eofAndEmptySpans() {
        var parser = new SkipLexModelParser();
        String input = "a=1;\r\n";
        var range = parser.parse(input).getRoot().getCodeRange();
        assertEquals(1, range.getStop().getLine());
        assertEquals(5, range.getStop().getCharPosInLine());
        assertEquals(input, selection(input, range.getStart().getIndex(), range.getLength()));
        var empty = parser.parse("").getRoot().getCodeRange();
        assertEquals(0, empty.getLength());
        assertEquals(-1, empty.getStop().getIndex());
        assertEquals("", selection("", empty.getStart().getIndex(), empty.getLength()));
    }
}
