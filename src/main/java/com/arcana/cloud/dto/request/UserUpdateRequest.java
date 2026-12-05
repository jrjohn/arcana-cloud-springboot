package com.arcana.cloud.dto.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@SuppressWarnings("java:S1068")
public class UserUpdateRequest {

    @Size(min = 3, max = 50, message = "Username must be between 3 and 50 characters")
    private String username;

    @Email(message = "Email must be valid")
    @Size(max = 100, message = "Email must not exceed 100 characters")
    private String email;

    @Size(min = 8, max = 100, message = "Password must be between 8 and 100 characters")
    private String password;

    @Size(max = 50, message = "First name must not exceed 50 characters")
    private String firstName;

    @Size(max = 50, message = "Last name must not exceed 50 characters")
    private String lastName;

    private Boolean isActive; // safe-qube:allow(java-privileged-field-in-request-dto) admin-only: UserUpdateAuthorizer rejects non-admins (403), proven live by .safe-qube-authz.yaml until=2027-12-01

    private Boolean isVerified; // safe-qube:allow(java-privileged-field-in-request-dto) admin-only: UserUpdateAuthorizer rejects non-admins (403), proven live by .safe-qube-authz.yaml until=2027-12-01
}
