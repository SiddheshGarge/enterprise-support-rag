package io.github.siddheshgarge.supportrag.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("stub")
class SupportControllerTest {

    @Autowired MockMvc mockMvc;

    @Test
    void healthIsUp() throws Exception {
        mockMvc.perform(get("/api/health")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void ingestThenChatReturnsCitations() throws Exception {
        mockMvc.perform(post("/api/documents").contentType(MediaType.APPLICATION_JSON).content("""
                {"title":"Leave Policy","source":"kb/leave.md",
                 "content":"Employees get 24 days of annual leave. Apply for leave in the HR portal at least 5 days ahead."}
                """)).andExpect(status().isAccepted()).andExpect(jsonPath("$.chunksIndexed").isNumber());

        mockMvc.perform(post("/api/chat").contentType(MediaType.APPLICATION_JSON)
                .content("{\"question\":\"How many days of annual leave do employees get?\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.citations[0].title").value("Leave Policy"));
    }

    @Test
    void rejectsOverlongQuestion() throws Exception {
        String longQuestion = "x".repeat(2001);
        mockMvc.perform(post("/api/chat").contentType(MediaType.APPLICATION_JSON)
                .content("{\"question\":\"" + longQuestion + "\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void rejectsBlankQuestion() throws Exception {
        mockMvc.perform(post("/api/chat").contentType(MediaType.APPLICATION_JSON)
                .content("{\"question\":\"   \"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void rejectsDocumentWithBlankFields() throws Exception {
        mockMvc.perform(post("/api/documents").contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"\",\"source\":\"kb/leave.md\",\"content\":\"Leave policy text.\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/documents").contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"Leave Policy\",\"source\":\"kb/leave.md\",\"content\":\"\"}"))
                .andExpect(status().isBadRequest());
    }
}
