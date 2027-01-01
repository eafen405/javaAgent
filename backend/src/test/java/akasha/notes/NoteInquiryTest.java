package akasha.notes;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.http.MediaType.TEXT_EVENT_STREAM;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "akasha.data-dir=")
@ActiveProfiles("demo")
@AutoConfigureMockMvc
class NoteInquiryTest {
    private static final String TITLE = "临时观测札记";
    private static final String TEXT = "临时观测札记：我猜遮板曾经卡住。";
    private final MockHttpSession owner = new MockHttpSession();
    private final MockHttpSession other = new MockHttpSession();
    @Autowired MockMvc web;
    @Autowired ObjectMapper mapper;

    @Test
    void consentAppliesOnlyToOneInquiryAndNeverOpensPublicPassageAccess() throws Exception {
        String id = createNote();
        String selected = stream(inquiry(owner, "morning", id));
        List<JsonNode> notes = new ArrayList<>();
        String delta = "event: delta\ndata: ";
        for (String frame : selected.split("\n\n")) {
            if (!frame.startsWith(delta)) continue;
            for (JsonNode citation : mapper.readTree(frame.substring(delta.length())).required("citations")) {
                if ("NOTE".equals(citation.path("sourceType").asText())) notes.add(citation);
            }
        }
        assertThat(notes).singleElement().satisfies(note -> {
            assertThat(note.path("passageId").asText()).isEqualTo("note:" + id);
            assertThat(note.path("originId").asText()).isEqualTo("note:" + id);
            assertThat(note.path("title").asText()).isEqualTo(TITLE);
            assertThat(note.path("text").asText()).isEqualTo(TEXT);
        });

        assertThat(stream(inquiry(owner, "morning"))).doesNotContain(id, TITLE, TEXT, "\"NOTE\"", "note:");
        web.perform(get("/api/v1/notes").session(owner).param("progressId", "morning"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].noteId").value(id));
        web.perform(get("/api/v1/notes").session(other).param("progressId", "morning"))
                .andExpect(status().isOk()).andExpect(content().json("[]"));
        for (var session : List.of(owner, other)) {
            unavailable(get("/api/v1/passages/{passageId}", "note:" + id).session(session)
                    .param("progressId", "morning"));
        }
    }

    @Test
    void rejectsUnauthorizedAndDuplicateSelectionsBeforeStreaming() throws Exception {
        String id = createNote();
        JsonNode restricted = unavailable(inquiry(owner, "start", id));
        assertThat(unavailable(inquiry(other, "morning", id))).isEqualTo(restricted);
        web.perform(inquiry(owner, "morning", id, id))
                .andExpect(request().asyncNotStarted()).andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(APPLICATION_JSON))
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        web.perform(delete("/api/v1/notes/{id}", id).session(owner)).andExpect(status().isNoContent());
        assertThat(unavailable(inquiry(owner, "morning", id))).isEqualTo(restricted);
    }

    private String createNote() throws Exception {
        var input = mapper.createObjectNode().put("title", TITLE).put("text", TEXT).put("requiredProgressId", "morning");
        var response = web.perform(post("/api/v1/notes").session(owner).contentType(APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(input)))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.noteId").isNotEmpty())
                .andReturn().getResponse();
        return mapper.readTree(response.getContentAsByteArray()).required("noteId").asText();
    }

    private MockHttpServletRequestBuilder inquiry(MockHttpSession session, String progress, String... ids)
            throws IOException {
        var sample = new ClassPathResource("examples/question.json");
        var input = mapper.readValue(sample.getContentAsByteArray(), ObjectNode.class);
        input.put("progressId", progress);
        input.remove("noteIds");
        if (ids.length > 0) input.set("noteIds", mapper.valueToTree(ids));
        return post("/api/v1/inquiries").session(session).contentType(APPLICATION_JSON)
                .content(mapper.writeValueAsBytes(input));
    }

    private String stream(MockHttpServletRequestBuilder inquiry) throws Exception {
        var pending = web.perform(inquiry).andExpect(request().asyncStarted()).andReturn();
        String body = web.perform(asyncDispatch(pending)).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(TEXT_EVENT_STREAM))
                .andReturn().getResponse().getContentAsString(UTF_8);
        assertThat(body).contains("event: tool", "event: delta", "dock.1", "log.1")
                .doesNotContain("event: error").endsWith("event: done\ndata: {\"outcome\":\"answered\"}\n\n");
        return body;
    }

    private JsonNode unavailable(MockHttpServletRequestBuilder requestBuilder) throws Exception {
        var response = web.perform(requestBuilder).andExpect(request().asyncNotStarted())
                .andExpect(status().isNotFound()).andExpect(content().contentTypeCompatibleWith(APPLICATION_JSON))
                .andExpect(jsonPath("$.code").value("NOT_FOUND")).andExpect(jsonPath("$.message").isNotEmpty())
                .andReturn().getResponse();
        assertThat(response.getContentAsString(UTF_8)).doesNotContain(TITLE, TEXT, "event:");
        return mapper.readTree(response.getContentAsByteArray());
    }
}
