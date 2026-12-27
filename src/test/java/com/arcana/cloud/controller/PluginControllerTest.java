package com.arcana.cloud.controller;

import com.arcana.cloud.dto.response.PluginHealthResponse;
import com.arcana.cloud.dto.response.PluginResponse;
import com.arcana.cloud.exception.GlobalExceptionHandler;
import com.arcana.cloud.plugin.runtime.PluginException;
import com.arcana.cloud.plugin.runtime.PluginException.Reason;
import com.arcana.cloud.service.PluginService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PluginControllerTest {

    private static final PluginResponse PLUGIN =
        new PluginResponse("a", "Plugin A", "1.2.3", "ACTIVE", Instant.parse("2026-01-01T00:00:00Z"));

    private final PluginService service = mock(PluginService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new PluginController(service))
            .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @Test
    void listsAndShowsPlugins() throws Exception {
        when(service.list()).thenReturn(List.of(PLUGIN));
        when(service.get("a")).thenReturn(PLUGIN);
        mvc.perform(get("/api/v1/plugins")).andExpect(status().isOk())
            .andExpect(jsonPath("$.data[0].key").value("a"));
        mvc.perform(get("/api/v1/plugins/a")).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.version").value("1.2.3"))
            .andExpect(jsonPath("$.data.state").value("ACTIVE"));
    }

    @Test
    void installsStartsStopsAndRemoves() throws Exception {
        when(service.install(any())).thenReturn(PLUGIN);
        when(service.enable("a")).thenReturn(PLUGIN);
        when(service.disable("a")).thenReturn(PLUGIN);
        mvc.perform(multipart("/api/v1/plugins/install")
            .file(new MockMultipartFile("file", "a.jar", null, new byte[] {1}))).andExpect(status().isCreated());
        mvc.perform(post("/api/v1/plugins/a/enable")).andExpect(status().isOk());
        mvc.perform(post("/api/v1/plugins/a/disable")).andExpect(status().isOk());
        mvc.perform(delete("/api/v1/plugins/a")).andExpect(status().isOk());
        verify(service).uninstall("a");
    }

    @ParameterizedTest
    @CsvSource({"a.txt,x,File must be a JAR file", "a.jar,'',No file provided"})
    void refusesAnUploadThatIsNoJar(String name, String content, String message) throws Exception {
        mvc.perform(multipart("/api/v1/plugins/install")
                .file(new MockMultipartFile("file", name, null, content.getBytes())))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value(message));
        verify(service, never()).install(any());
    }

    @ParameterizedTest
    @CsvSource({"UNAVAILABLE,503", "NOT_FOUND,404", "ALREADY_INSTALLED,409", "REJECTED,422", "FAILED,500"})
    void answersWithTheReasonOfAFailure(Reason reason, int expected) throws Exception {
        when(service.enable("a")).thenThrow(new PluginException(reason, "the reason"));
        mvc.perform(post("/api/v1/plugins/a/enable")).andExpect(status().is(expected))
            .andExpect(jsonPath("$.message").value("the reason"));
    }

    @ParameterizedTest
    @CsvSource({"false,false,200,UP", "true,true,200,UP", "true,false,503,DOWN"})
    void reportsReadiness(boolean enabled, boolean running, int expected, String state) throws Exception {
        when(service.health()).thenReturn(new PluginHealthResponse(enabled, running, 0, 0, 0, null));
        mvc.perform(get("/api/v1/plugins/health")).andExpect(status().is(expected))
            .andExpect(jsonPath("$.data.enabled").value(enabled));
        mvc.perform(get("/api/v1/plugins/health/ready")).andExpect(status().is(expected))
            .andExpect(jsonPath("$.status").value(state));
        mvc.perform(get("/api/v1/plugins/health/live")).andExpect(status().isOk());
    }
}
