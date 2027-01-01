package akasha.retrieval;

import akasha.retrieval.EvidenceIndex.Passage;
import akasha.retrieval.EvidenceIndex.SourceType;

import java.text.Normalizer;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

record Keywords(String phrase, Set<String> terms) {
    private static final Pattern TOKEN = Pattern.compile("\\p{IsHan}+|[a-z0-9]++(?:[._-][a-z0-9]++)*+");
    private static final Set<String> QUESTION_WORDS = Set.of("真的", "什么", "怎么", "是否", "不是", "是不", "了吗");

    static Keywords of(Passage passage, Set<String> entities) {
        // Never form a phrase across fields or relate two notes via the shared location label.
        String fields = String.join("\n", passage.title(), passage.text(),
                passage.speaker() == null ? "" : passage.speaker(),
                passage.sourceType() == SourceType.NOTE ? "" : passage.location());
        return tokenize(fields, entities);
    }

    static Keywords query(String text) {
        return tokenize(text == null ? "" : text.strip(), Set.of());
    }

    private static Keywords tokenize(String text, Set<String> entities) {
        String phrase = Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        Set<String> terms = new HashSet<>(entities);
        var matcher = TOKEN.matcher(phrase);
        while (matcher.find()) {
            String token = matcher.group();
            if (!Character.isIdeographic(token.codePointAt(0))) {
                terms.add(token);
                continue;
            }
            // Use adjacent characters, never isolated character overlap in a longer question.
            int[] chars = token.codePoints().toArray();
            for (int i = 1; i < chars.length; i++) {
                terms.add(new String(chars, i - 1, 2));
                // Keep literal pairs and also match the shorter verb-object form: 熄了灯 -> 熄灯.
                if (i >= 2 && chars[i - 1] == '了') {
                    terms.add(new String(new int[]{chars[i - 2], chars[i]}, 0, 2));
                }
            }
        }
        terms.removeAll(QUESTION_WORDS);
        return new Keywords(phrase, Set.copyOf(terms));
    }

    boolean isEmpty() {
        return terms.isEmpty() && !singleCharacter();
    }

    private boolean singleCharacter() {
        return !phrase.isEmpty() && Character.isIdeographic(phrase.codePointAt(0))
                && phrase.length() == Character.charCount(phrase.codePointAt(0));
    }

    int score(Keywords candidate) {
        int hits = overlap(candidate);
        if ((hits > 0 || singleCharacter()) && candidate.phrase.contains(phrase)) {
            return hits + terms.size() + 1;
        }
        return hits;
    }

    int overlap(Keywords candidate) {
        int hits = 0;
        for (String term : terms) {
            if (candidate.terms.contains(term)) {
                hits++;
            }
        }
        return hits;
    }
}
