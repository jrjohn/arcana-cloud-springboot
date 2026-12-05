package com.arcana.cloud.security;

import com.arcana.cloud.dto.request.UserUpdateRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/**
 * Field-level authorization for user updates (CWE-915 mass assignment).
 *
 * <p>{@code @PreAuthorize} on the endpoint only decides <em>whose</em> record the caller may
 * touch; this check decides <em>which fields</em>. Account-state fields (isActive, isVerified)
 * may only be changed by an ADMIN. A non-admin that sends them is rejected with 403 instead of
 * having them silently dropped, so the client learns it is not allowed.
 *
 * <p>Runs in the controller layer on purpose: in layered deployments the service layer is a
 * remote call (HTTP/gRPC) and does not carry the caller's security context.
 */
@Component
public class UserUpdateAuthorizer {

    private static final String ROLE_ADMIN = "ROLE_ADMIN";

    public void checkPrivilegedFields(UserUpdateRequest request) {
        if (request == null || !touchesPrivilegedFields(request)) {
            return;
        }
        if (!isAdmin()) {
            throw new AccessDeniedException("Only administrators may change isActive / isVerified");
        }
    }

    static boolean touchesPrivilegedFields(UserUpdateRequest request) {
        return request.getIsActive() != null || request.getIsVerified() != null;
    }

    private boolean isAdmin() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.isAuthenticated()
            && auth.getAuthorities().stream().anyMatch(a -> ROLE_ADMIN.equals(a.getAuthority()));
    }
}
