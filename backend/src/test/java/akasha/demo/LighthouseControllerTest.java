package akasha.demo;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.http.MediaType.TEXT_EVENT_STREAM;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "akasha.data-dir=")
@ActiveProfiles("demo")
@AutoConfigureMockMvc
class LighthouseControllerTest {
    @Autowired MockMvc web;

    @Test
    void revealsTheLogOnlyAfterThePrologue() throws Exception {
        web.perform(get("/api/v1/progress")).andExpect(status().isOk())
                .andExpect(header().string("X-Akasha-Mode", "demo"))
                .andExpect(header().string("X-Akasha-Corpus", "lighthouse"))
                .andExpect(jsonPath("$[0].progressId").value("start"));
        String input = new ClassPathResource("examples/question.json").getContentAsString(UTF_8);
        assertThat(replay(input.replace("morning", "start")))
                .isEqualTo(new ClassPathResource("examples/prologue.sse").getContentAsString(UTF_8))
                .contains("insufficient", "dock.1").doesNotContain("log.1", "值班簿");
        assertThat(replay(input)).isEqualTo(new ClassPathResource("examples/answer.sse").getContentAsString(UTF_8));
        assertThat(replay("""
                {"question":"那件事呢？","progressId":"start"}
                """)).isEqualTo(new ClassPathResource("examples/clarify.sse").getContentAsString(UTF_8));
    }

    @Test
    void readsOnlyTheCurrentSceneAndHidesUnavailablePassages() throws Exception {
        web.perform(get("/api/v1/passages/dock.1").param("progressId", "start"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[1].passageId").value("dock.2"));
        web.perform(get("/api/v1/passages/log.1").param("progressId", "start"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        web.perform(get("/api/v1/passages/log.1").param("progressId", "morning"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].passageId").value("log.1"))
                .andExpect(jsonPath("$[0].speaker").doesNotExist());
    }

    @Test
    void rejectsUnknownProgressBeforeStreaming() throws Exception {
        web.perform(post("/api/v1/inquiries").contentType(APPLICATION_JSON)
                        .content("""
                                {"question":"灯塔？","progressId":"missing"}
                                """))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    private String replay(String json) throws Exception {
        var pending = web.perform(post("/api/v1/inquiries").contentType(APPLICATION_JSON).content(json))
                .andExpect(request().asyncStarted()).andReturn();
        return web.perform(asyncDispatch(pending)).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(TEXT_EVENT_STREAM))
                .andReturn().getResponse().getContentAsString(UTF_8);
    }
}
