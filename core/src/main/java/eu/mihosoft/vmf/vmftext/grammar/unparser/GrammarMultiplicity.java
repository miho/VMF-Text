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
package eu.mihosoft.vmf.vmftext.grammar.unparser;

import eu.mihosoft.vmf.vmftext.StringUtil;
import eu.mihosoft.vmf.vmftext.grammar.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Lower bounds that hold for every derivation of a concrete model type. */
public final class GrammarMultiplicity {
    private GrammarMultiplicity() {}

    public static void apply(GrammarModel model, UnparserModel grammar) {
        Map<String, List<AlternativeBase>> byType = new LinkedHashMap<>();
        for (UPRule rule : grammar.getRules()) {
            for (AlternativeBase alt : rule.getAlternatives()) {
                String type = alt instanceof LabeledAlternative
                        ? ((LabeledAlternative) alt).getName() : rule.getName();
                byType.computeIfAbsent(StringUtil.firstToUpper(type), k -> new ArrayList<>()).add(alt);
            }
        }
        for (RuleClass type : model.getRuleClasses()) {
            List<AlternativeBase> alternatives = byType.get(type.nameWithUpper());
            if (alternatives == null || !type.getChildClasses().isEmpty()) {
                continue;
            }
            Map<String, Integer> required = minimum(alternatives);
            for (Property prop : type.getProperties()) {
                int lower = required.getOrDefault(prop.getName(), 0);
                if (lower == 0 || prop.getAnnotations().stream()
                        .anyMatch(a -> a.getText().contains("Multiplicity"))) {
                    continue;
                }
                // A scalar label can occur more than once but stores just one value.
                int bound = prop.getType().isArrayType() ? lower : 1;
                prop.getAnnotations().add(PropertyAnnotation.newBuilder()
                        .withText("@eu.mihosoft.vmf.core.Multiplicity(lower = " + bound + ")").build());
            }
        }
    }

    private static Map<String, Integer> minimum(List<AlternativeBase> alternatives) {
        Map<String, Integer> result = new LinkedHashMap<>();
        boolean first = true;
        for (AlternativeBase alternative : alternatives) {
            Map<String, Integer> counts = new LinkedHashMap<>();
            for (UPElement element : alternative.getElements()) {
                // Optional and zero-or-more groups (including non-greedy variants)
                // make no contribution. A mandatory repetition contributes once.
                if (element.ebnfOptional() || element.ebnfZeroMany()
                        || element.getText().endsWith("*?") || element.getText().endsWith("??")) {
                    continue;
                }
                if (element instanceof UPNamedElement || element instanceof UPNamedSubRuleElement) {
                    counts.merge(((WithName) element).getName(), 1, Integer::sum);
                } else if (element instanceof UPSubRuleElement) {
                    minimum(((UPSubRuleElement) element).getAlternatives())
                            .forEach((name, n) -> counts.merge(name, n, Integer::sum));
                }
            }
            if (first) {
                result.putAll(counts);
                first = false;
            } else {
                result.keySet().retainAll(counts.keySet());
                result.replaceAll((key, n) -> Math.min(n, counts.get(key)));
            }
        }
        return result;
    }
}
