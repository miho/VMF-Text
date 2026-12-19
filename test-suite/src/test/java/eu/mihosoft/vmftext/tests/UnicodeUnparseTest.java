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

import eu.mihosoft.vmftext.tests.json.ArrayValue;
import eu.mihosoft.vmftext.tests.json.NumberValue;
import eu.mihosoft.vmftext.tests.json.parser.JSONModelParser;
import eu.mihosoft.vmftext.tests.json.unparser.JSONModelUnparser;
import eu.mihosoft.vmftext.tests.matchcorrectalt.parser.MatchCorrectAltTestModelParser;
import eu.mihosoft.vmftext.tests.matchcorrectalt.unparser.MatchCorrectAltTestModelUnparser;
import eu.mihosoft.vmftext.tests.skiplex.parser.SkipLexModelParser;
import eu.mihosoft.vmftext.tests.skiplex.unparser.SkipLexModelUnparser;
import java.io.StringWriter;
import java.nio.charset.Charset;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class UnicodeUnparseTest {
    private static final String FRUIT = "\uD83E\uDD5D";

    @Test
    public void tokenSurvivesAllStringOverloadsAndAnEdit() {
        String expectedCharset = System.getProperty("vmftext.expectedCharset");
        if (expectedCharset != null) {
            assertEquals(Charset.forName(expectedCharset), Charset.defaultCharset());
        }
        String source = "[\"" + FRUIT + "\", 123]";
        var model = new JSONModelParser().parse(source);
        var printer = new JSONModelUnparser();
        var writer = new StringWriter();
        printer.unparse(model, writer);
        assertEquals(source, writer.toString());
        assertEquals(source, printer.unparse(model));
        assertEquals(source, printer.unparse(model.getRoot()));
        assertEquals(source, model.getRoot().asString());

        var array = ((ArrayValue) model.getRoot().getValue()).getValue();
        ((NumberValue) array.getValues().get(1)).setValue(456.0);
        assertEquals(source.replace("123", "456.0"), printer.unparse(model));
    }

    @Test
    public void skippedAndHiddenCommentsSurviveAnEdit() {
        String source = "// " + FRUIT + "\nabc /*" + FRUIT + "*/ = 1;";
        var model = new SkipLexModelParser().parse(source);
        model.getRoot().getStmts().get(0).setName("xyz");
        assertEquals(source.replace("abc", "xyz"), new SkipLexModelUnparser().unparse(model));
    }

    @Test
    public void alternativeMatchingBuffersCharacters() {
        // The name, number and terminal alternatives all bind the same property.
        String source = "name: /*" + FRUIT + "*/ abc";
        var model = new MatchCorrectAltTestModelParser().parse(source);
        assertEquals(source, new MatchCorrectAltTestModelUnparser().unparse(model));
    }
}
