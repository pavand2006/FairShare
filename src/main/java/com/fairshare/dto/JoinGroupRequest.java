package com.fairshare.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Locale;

public class JoinGroupRequest {

    @NotBlank(message = "Invitation code is required.")
    @Size(min = 4, max = 16, message = "Please enter a valid invitation code.")
    private String inviteCode;

    public String getInviteCode() {
        return inviteCode;
    }

    public void setInviteCode(String inviteCode) {
        this.inviteCode = inviteCode == null ? null : inviteCode.trim().toUpperCase(Locale.ROOT);
    }
}
