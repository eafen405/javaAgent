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

@SpringBootTest
@ActiveProfiles("demo")
@AutoConfigureMockMvc
class LighthouseControllerTest {
    @Autowired MockMvc web;

    @Test
    void revealsTheLogOnlyAfterThePrologue() throws Exception {
        web.perform(get("/api/v1/progress")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].progressId").value("start"));
        String input = new ClassPathResource("examples/question.json").getContentAsString(UTF_8);
        assertThat(replay(input.replace("morning", "start")))
                .contains("insufficient", "dock.1").doesNotContain("log.1", "值班簿");
        assertThat(replay(input)).isEqualTo(new ClassPathResource("examples/answer.sse").getContentAsString(UTF_8));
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
