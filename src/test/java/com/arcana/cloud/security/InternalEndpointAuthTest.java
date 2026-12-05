package com.arcana.cloud.security;

import com.arcana.cloud.entity.User;
import com.arcana.cloud.entity.UserRole;
import com.arcana.cloud.service.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * /internal/** must require the shared service token (not only network isolation).
 * Runs as the service layer in HTTP mode, where InternalUserController is active.
 */
@SpringBootTest(properties = {
    "deployment.layer=service",
    "communication.protocol=http",
    "internal.service.token=" + InternalEndpointAuthTest.TOKEN
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class InternalEndpointAuthTest {

    static final String TOKEN = "0123456789abcdef0123456789abcdef-test";
    private static final String BODY = "{\"isActive\":false,\"isVerified\":true}";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private UserService userService;

    @Test
    void updateWithoutTokenIsRejected() throws Exception {
        mockMvc.perform(put("/internal/api/v1/users/1")
                .contentType(MediaType.APPLICATION_JSON).content(BODY))
            .andExpect(status().isUnauthorized());
        verify(userService, never()).updateUser(anyLong(), any());
    }

    @Test
    void getWithoutTokenIsRejected() throws Exception {
        mockMvc.perform(get("/internal/api/v1/users/1"))
            .andExpect(status().isUnauthorized());
    }

    @Test
    void wrongTokenIsRejected() throws Exception {
        mockMvc.perform(put("/internal/api/v1/users/1")
                .header(InternalServiceToken.HEADER, TOKEN + "x")
                .contentType(MediaType.APPLICATION_JSON).content(BODY))
            .andExpect(status().isUnauthorized());
        verify(userService, never()).updateUser(anyLong(), any());
    }

    @Test
    void correctTokenReachesController() throws Exception {
        User user = User.builder().id(1L).username("u1").email("u1@example.com")
            .role(UserRole.USER).build();
        when(userService.getUserById(1L)).thenReturn(user);
        mockMvc.perform(get("/internal/api/v1/users/1")
                .header(InternalServiceToken.HEADER, TOKEN))
            .andExpect(status().isOk());
        verify(userService).getUserById(1L);
    }
}
