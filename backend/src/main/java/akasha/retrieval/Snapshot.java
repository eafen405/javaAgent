package akasha.retrieval;

import akasha.retrieval.EvidenceIndex.Passage;
import akasha.retrieval.EvidenceIndex.Progress;
import akasha.retrieval.EvidenceIndex.SourceType;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static java.nio.charset.StandardCharsets.UTF_8;

record Snapshot(List<Progress> progress, Map<String, Integer> ranks, Map<String, Entry> entries,
                Map<Scene, List<Entry>> scenes) {
    private static final ObjectReader JSON = new ObjectMapper().reader()
            .without(JsonParser.Feature.AUTO_CLOSE_SOURCE)
            .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                    DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY);
    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9._-]*");
    private static final Set<String> FIELDS = Set.of("passageId", "originId", "documentId", "sourceType",
            "revision", "title", "location", "sourceUrl", "gameVersion", "sceneId", "branchId", "position",
            "requiredProgressId", "speaker", "text", "entities");

    record Scene(String documentId, String sceneId, String branchId) {}

    record Entry(Passage passage, Scene scene, long position, int required, Set<String> entities, Keywords keywords) {
        Entry(Passage passage, Scene scene, long position, int required, Set<String> entities) {
            this(passage, scene, position, required, entities, Keywords.of(passage, entities));
        }
    }

    Integer rank(String id) {
        return id == null ? null : ranks.get(id);
    }

    static Snapshot load(InputStream progress, InputStream passages) throws IOException {
        List<Progress> steps = new ArrayList<>();
        Map<String, Integer> ranks = new HashMap<>();
        try {
            JsonNode table = JSON.readTree(new InputStreamReader(progress, UTF_8.newDecoder()));
            check(table.isArray() && !table.isEmpty());
            for (JsonNode row : table) {
                String id = id(row, "progressId");
                check(ranks.putIfAbsent(id, steps.size()) == null);
                steps.add(new Progress(id, text(row, "label")));
            }
        } catch (JsonProcessingException | IllegalArgumentException invalid) {
            throw new IOException("Invalid progress table");
        }

        var lines = new BufferedReader(new InputStreamReader(passages, UTF_8.newDecoder()));
        Map<String, Entry> entries = new LinkedHashMap<>();
        Map<Scene, List<Entry>> scenes = new HashMap<>();
        int number = 0;
        for (String line; (line = lines.readLine()) != null;) {
            number++;
            try {
                Entry entry = parse(JSON.readTree(line), ranks);
                check(entries.putIfAbsent(entry.passage().passageId(), entry) == null);
                scenes.computeIfAbsent(entry.scene(), ignored -> new ArrayList<>()).add(entry);
            } catch (JsonProcessingException | IllegalArgumentException invalid) {
                // Parser messages can contain raw material. Only report the offending line.
                throw new IOException("Invalid passage at line " + number);
            }
        }
        for (List<Entry> scene : scenes.values()) {
            scene.sort(Comparator.comparingLong(Entry::position));
            for (int i = 1; i < scene.size(); i++) {
                if (scene.get(i - 1).position() == scene.get(i).position()) {
                    throw new IOException("Duplicate passage position");
                }
            }
        }
        scenes.replaceAll((key, scene) -> List.copyOf(scene));
        return new Snapshot(List.copyOf(steps), Map.copyOf(ranks), Collections.unmodifiableMap(entries),
                Map.copyOf(scenes));
    }

    private static Entry parse(JsonNode row, Map<String, Integer> ranks) {
        check(row.isObject());
        row.fieldNames().forEachRemaining(name -> check(FIELDS.contains(name)));
        text(row, "revision");
        optional(row, "gameVersion");
        SourceType type = SourceType.valueOf(text(row, "sourceType"));
        check(type != SourceType.NOTE);
        String url = optional(row, "sourceUrl");
        if (url != null) {
            check(url.startsWith("https://") && URI.create(url).getHost() != null);
        }
        var passage = new Passage(id(row, "passageId"), id(row, "originId"), type, text(row, "title"),
                text(row, "location"), optional(row, "speaker"), text(row, "text"), url);
        var scene = new Scene(id(row, "documentId"), id(row, "sceneId"), id(row, "branchId"));
        JsonNode position = row.path("position");
        check(position.isIntegralNumber() && position.canConvertToLong() && position.longValue() >= 0);
        check(row.path("entities").isArray());
        Set<String> entities = new HashSet<>();
        for (JsonNode entity : row.get("entities")) {
            check(entity.isTextual() && ID.matcher(entity.textValue()).matches() && entities.add(entity.textValue()));
        }
        // Archive-only entries still participate in snapshot uniqueness checks, but no reader can reach this rank.
        String required = row.path("requiredProgressId").isNull() ? null : id(row, "requiredProgressId");
        return new Entry(passage, scene, position.longValue(), ranks.getOrDefault(required, ranks.size()),
                Set.copyOf(entities));
    }

    private static String id(JsonNode row, String field) {
        String value = text(row, field);
        check(ID.matcher(value).matches());
        return value;
    }

    private static String optional(JsonNode row, String field) {
        return row.has(field) ? text(row, field) : null;
    }

    private static String text(JsonNode row, String field) {
        JsonNode value = row.path(field);
        check(value.isTextual() && !value.textValue().isBlank());
        return value.textValue();
    }

    private static void check(boolean valid) {
        if (!valid) {
            throw new IllegalArgumentException();
        }
    }
}
