package com.arcana.cloud.security;

import com.arcana.cloud.controller.PluginController;
import com.arcana.cloud.scheduler.controller.JobController;
import com.arcana.cloud.scheduler.service.JobHistoryService;
import com.arcana.cloud.scheduler.service.JobManagementService;
import com.arcana.cloud.service.PluginService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.ContextConfiguration;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * Installing plugins and controlling the scheduler needs the ADMIN role, not just a login.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = AdminOnlyEndpointsTest.Config.class)
class AdminOnlyEndpointsTest {

    @Configuration
    @EnableMethodSecurity
    @Import({PluginController.class, JobControllerConfig.class})
    static class Config {
    }

    @Configuration
    static class JobControllerConfig {
        @org.springframework.context.annotation.Bean
        JobController jobController(JobManagementService jobs, JobHistoryService history) {
            return new JobController(jobs, history);
        }
    }

    @MockitoBean
    private PluginService pluginService;
    @MockitoBean
    private JobManagementService jobManagementService;
    @MockitoBean
    private JobHistoryService jobHistoryService;
    @Autowired
    private PluginController plugins;
    @Autowired
    private JobController jobs;

    private final MockMultipartFile jar = new MockMultipartFile("file", "a.jar", null, new byte[] {1});

    @Test
    @WithMockUser(roles = "USER")
    void aNormalUserIsRefused() {
        assertThrows(AccessDeniedException.class, () -> plugins.listPlugins());
        assertThrows(AccessDeniedException.class, () -> plugins.getPlugin("a"));
        assertThrows(AccessDeniedException.class, () -> plugins.installPlugin(jar));
        assertThrows(AccessDeniedException.class, () -> plugins.enablePlugin("a"));
        assertThrows(AccessDeniedException.class, () -> plugins.disablePlugin("a"));
        assertThrows(AccessDeniedException.class, () -> plugins.uninstallPlugin("a"));
        assertThrows(AccessDeniedException.class, () -> jobs.shutdownScheduler(true));
        assertThrows(AccessDeniedException.class, () -> jobs.deleteJob("g", "n"));
        verifyNoInteractions(pluginService, jobManagementService);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void anAdminIsAllowed() throws Exception {
        assertDoesNotThrow(() -> plugins.installPlugin(jar));
        jobs.shutdownScheduler(true);
        verify(jobManagementService).shutdownScheduler(true);
    }
}
