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
package eu.mihosoft.vmftext.tests.entrycollision;

import eu.mihosoft.vmftext.tests.autoentry.parser.AutoEntryModelParser;
import eu.mihosoft.vmftext.tests.autoentry.unparser.AutoEntryModelUnparser;
import eu.mihosoft.vmftext.tests.entrycollision.parser.ConfigModelParser;
import eu.mihosoft.vmftext.tests.entrycollision.unparser.ConfigModelUnparser;
import java.util.List;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class EntryRuleTest {
    @Test
    public void editEntryWithoutShadowingTheTarget() {
        var parser = new ConfigModelParser();
        var printer = new ConfigModelUnparser();
        String source = "set(mode) = low;";
        var model = parser.parse(source);
        Entry entry = model.getRoot().getEntries().get(0);
        assertEquals("mode", entry.getKey());
        assertEquals(source, printer.unparse(model));
        entry.setValue("high");
        assertEquals("set(mode) = high;", printer.unparse(model));
        assertEquals(model, parser.parse(printer.unparse(model)));
    }

    @Test
    public void autoLabelsAndListConversionsStillBindTheToken() {
        var parser = new AutoEntryModelParser();
        var printer = new AutoEntryModelUnparser();
        String source = "levels: 01, 2, 3";
        var model = parser.parse(source);
        var entry = model.getRoot().getEntry();
        assertEquals("levels", entry.getId());
        assertEquals(List.of(1, 2, 3), entry.getNumbers());
        assertEquals(source, printer.unparse(model));
        entry.getNumbers().set(1, 5);
        assertEquals("levels: 01, 5, 3", printer.unparse(model));
        assertEquals(model, parser.parse(printer.unparse(model)));
    }
}
