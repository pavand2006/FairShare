package com.fairshare.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "fairshare.email")
public class EmailProperties {

    private boolean enabled = false;
    private String brevoApiKey = "";
    private String fromAddress = "";
    private String fromName = "FairShare";
    private String brevoBaseUrl = "https://api.brevo.com";
    private boolean requireHttpsBaseUrl = false;
    private int connectTimeoutMs = 5000;
    private int readTimeoutMs = 5000;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getBrevoApiKey() {
        return brevoApiKey;
    }

    public void setBrevoApiKey(String brevoApiKey) {
        this.brevoApiKey = brevoApiKey;
    }

    public String getFromAddress() {
        return fromAddress;
    }

    public void setFromAddress(String fromAddress) {
        this.fromAddress = fromAddress;
    }

    public String getFromName() {
        return fromName;
    }

    public void setFromName(String fromName) {
        this.fromName = fromName;
    }

    public String getBrevoBaseUrl() {
        return brevoBaseUrl;
    }

    public void setBrevoBaseUrl(String brevoBaseUrl) {
        this.brevoBaseUrl = brevoBaseUrl;
    }

    public boolean isRequireHttpsBaseUrl() {
        return requireHttpsBaseUrl;
    }

    public void setRequireHttpsBaseUrl(boolean requireHttpsBaseUrl) {
        this.requireHttpsBaseUrl = requireHttpsBaseUrl;
    }

    public int getConnectTimeoutMs() {
        return connectTimeoutMs;
    }

    public void setConnectTimeoutMs(int connectTimeoutMs) {
        this.connectTimeoutMs = connectTimeoutMs;
    }

    public int getReadTimeoutMs() {
        return readTimeoutMs;
    }

    public void setReadTimeoutMs(int readTimeoutMs) {
        this.readTimeoutMs = readTimeoutMs;
    }
}
