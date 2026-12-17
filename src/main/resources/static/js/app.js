// FairShare client-side scripts
document.addEventListener("DOMContentLoaded", () => {
    const sidebar = document.getElementById("app-sidebar");
    const menuToggle = document.getElementById("menu-toggle");
    const sidebarClose = document.getElementById("sidebar-close");
    const backdrop = document.getElementById("sidebar-backdrop");

    if (!sidebar || !menuToggle || !backdrop) {
        return;
    }

    const openSidebar = () => {
        sidebar.classList.add("is-open");
        backdrop.hidden = false;
        menuToggle.setAttribute("aria-expanded", "true");
        document.body.classList.add("nav-open");
    };

    const closeSidebar = () => {
        sidebar.classList.remove("is-open");
        backdrop.hidden = true;
        menuToggle.setAttribute("aria-expanded", "false");
        document.body.classList.remove("nav-open");
    };

    menuToggle.addEventListener("click", () => {
        if (sidebar.classList.contains("is-open")) {
            closeSidebar();
        } else {
            openSidebar();
        }
    });

    if (sidebarClose) {
        sidebarClose.addEventListener("click", closeSidebar);
    }

    backdrop.addEventListener("click", closeSidebar);

    document.addEventListener("keydown", (event) => {
        if (event.key === "Escape" && sidebar.classList.contains("is-open")) {
            closeSidebar();
        }
    });
});

document.addEventListener("click", async (event) => {
    const copyBtn = event.target.closest("#copy-invite-btn");
    if (!copyBtn) {
        return;
    }

    const targetId = copyBtn.getAttribute("data-copy-target");
    const targetEl = targetId ? document.getElementById(targetId) : null;
    if (!targetEl) {
        return;
    }

    const code = targetEl.textContent.trim();
    const originalText = copyBtn.textContent;
    try {
        if (navigator.clipboard && navigator.clipboard.writeText) {
            await navigator.clipboard.writeText(code);
        } else {
            const temp = document.createElement("textarea");
            temp.value = code;
            document.body.appendChild(temp);
            temp.select();
            document.execCommand("copy");
            document.body.removeChild(temp);
        }
        copyBtn.textContent = "Copied!";
        setTimeout(() => {
            copyBtn.textContent = originalText;
        }, 1800);
    } catch (err) {
        copyBtn.textContent = "Copy failed";
        setTimeout(() => {
            copyBtn.textContent = originalText;
        }, 1800);
    }
});

document.addEventListener("DOMContentLoaded", () => {
    const methodRadios = document.querySelectorAll('input[name="splitMethod"]');
    const amountInput = document.getElementById("amount");
    const remainingBanner = document.getElementById("custom-remaining-banner");
    const remainingValue = document.getElementById("custom-remaining-value");
    const checkboxes = document.querySelectorAll(".participant-checkbox");
    const shareWraps = document.querySelectorAll(".custom-share-wrap");
    const shareInputs = document.querySelectorAll(".custom-share-input");

    if (!methodRadios.length || !remainingBanner) {
        return;
    }

    const isCustomMode = () => {
        const checked = document.querySelector('input[name="splitMethod"]:checked');
        return checked && checked.value === "CUSTOM";
    };

    const updateCustomSplitUI = () => {
        const custom = isCustomMode();
        remainingBanner.hidden = !custom;

        shareWraps.forEach((wrap) => {
            const uid = wrap.getAttribute("data-share-for");
            const cb = document.querySelector(`.participant-checkbox[data-user-id="${uid}"]`);
            const input = wrap.querySelector(".custom-share-input");
            const enabled = custom && cb && cb.checked;

            wrap.style.display = custom ? "inline-flex" : "none";
            if (input) {
                input.disabled = !enabled;
                if (!enabled && custom) {
                    input.value = "";
                }
            }
        });

        if (custom && amountInput && remainingValue) {
            const totalPaise = Math.round((parseFloat(amountInput.value) || 0) * 100);
            let allocatedPaise = 0;
            shareInputs.forEach((input) => {
                if (!input.disabled) {
                    allocatedPaise += Math.round((parseFloat(input.value) || 0) * 100);
                }
            });
            const diffPaise = totalPaise - allocatedPaise;
            const sign = diffPaise < 0 ? "-" : "";
            const absRupees = (Math.abs(diffPaise) / 100).toFixed(2);
            remainingValue.textContent = `${sign}₹${absRupees}`;
            remainingBanner.classList.toggle("is-balanced", diffPaise === 0 && totalPaise > 0);
            remainingBanner.classList.toggle("is-mismatch", diffPaise !== 0);
        }
    };

    methodRadios.forEach((radio) => radio.addEventListener("change", updateCustomSplitUI));
    checkboxes.forEach((cb) => cb.addEventListener("change", updateCustomSplitUI));
    shareInputs.forEach((input) => input.addEventListener("input", updateCustomSplitUI));
    if (amountInput) {
        amountInput.addEventListener("input", updateCustomSplitUI);
    }

    updateCustomSplitUI();
});

document.addEventListener("submit", (event) => {
    const form = event.target.closest("form[data-confirm]");
    if (!form) {
        return;
    }
    const message = form.getAttribute("data-confirm");
    if (message && !window.confirm(message)) {
        event.preventDefault();
    }
});

document.addEventListener("DOMContentLoaded", () => {
    const container = document.getElementById("live-sync-container");
    if (!container) {
        return;
    }

    const liveUrl = container.getAttribute("data-live-url");
    const baseInterval = Math.max(3000, parseInt(container.getAttribute("data-live-interval") || "15000", 10));
    if (!liveUrl) {
        return;
    }

    const statusBanner = document.getElementById("live-sync-status");
    let timerId = null;
    let inFlight = false;
    let stopped = false;
    let failures = 0;
    let currentEtag = null;

    const showStatusNotice = (message, linkHref, linkLabel) => {
        if (!statusBanner) {
            return;
        }
        statusBanner.textContent = message + " ";
        if (linkHref && linkLabel) {
            const link = document.createElement("a");
            link.href = linkHref;
            link.textContent = linkLabel;
            link.className = "link-muted";
            statusBanner.appendChild(link);
        }
        statusBanner.hidden = false;
    };

    const clearTimer = () => {
        if (timerId !== null) {
            clearTimeout(timerId);
            timerId = null;
        }
    };

    const scheduleNext = () => {
        clearTimer();
        if (stopped || document.hidden) {
            return;
        }
        const delay = failures === 0
            ? baseInterval
            : Math.min(60000, baseInterval * Math.pow(2, Math.min(failures, 4)));
        timerId = setTimeout(pollOnce, delay);
    };

    const isEditingInsideContainer = () => {
        const active = document.activeElement;
        if (!active || !container.contains(active)) {
            return false;
        }
        const tag = active.tagName;
        return tag === "INPUT" || tag === "SELECT" || tag === "TEXTAREA";
    };

    const pollOnce = async () => {
        if (stopped || document.hidden || inFlight) {
            return;
        }
        inFlight = true;
        try {
            const headers = { "X-Requested-With": "XMLHttpRequest" };
            if (currentEtag) {
                headers["If-None-Match"] = currentEtag;
            }
            const response = await fetch(liveUrl, {
                method: "GET",
                headers,
                credentials: "same-origin",
                redirect: "manual"
            });

            if (response.type === "opaqueredirect" || response.status === 401) {
                stopped = true;
                clearTimer();
                showStatusNotice("Your session has expired.", "/login", "Log in again");
                return;
            }

            if (response.status === 403 || response.status === 404) {
                stopped = true;
                clearTimer();
                showStatusNotice("This group is no longer accessible.", "/groups", "Back to groups");
                return;
            }

            if (response.status === 304) {
                failures = 0;
                return;
            }

            if (!response.ok) {
                failures += 1;
                return;
            }

            failures = 0;
            const nextEtag = response.headers.get("ETag");
            const html = await response.text();
            if (!isEditingInsideContainer()) {
                if (nextEtag) {
                    currentEtag = nextEtag;
                }
                const scrollY = window.scrollY;
                container.innerHTML = html;
                window.scrollTo(0, scrollY);
            }
        } catch (err) {
            failures += 1;
        } finally {
            inFlight = false;
            scheduleNext();
        }
    };

    document.addEventListener("visibilitychange", () => {
        if (document.hidden) {
            clearTimer();
        } else if (!stopped) {
            pollOnce();
        }
    });

    scheduleNext();
});

document.addEventListener("DOMContentLoaded", () => {
    const sharedRememberMe = document.getElementById("remember-me");
    const googleRememberHidden = document.getElementById("google-remember-me-hidden");
    const oauthForm = googleRememberHidden ? googleRememberHidden.closest("form") : null;

    if (sharedRememberMe && googleRememberHidden) {
        const syncRememberMe = () => {
            googleRememberHidden.value = sharedRememberMe.checked ? "true" : "false";
        };
        syncRememberMe();
        sharedRememberMe.addEventListener("change", syncRememberMe);
        if (oauthForm) {
            oauthForm.addEventListener("submit", syncRememberMe);
        }
    }
});

document.addEventListener("click", (event) => {
    const toggleBtn = event.target.closest("[data-password-toggle]");
    if (!toggleBtn) {
        return;
    }

    const inputId = toggleBtn.getAttribute("data-password-toggle");
    const input = inputId ? document.getElementById(inputId) : null;
    if (!input) {
        return;
    }

    const showing = input.type === "text";
    input.type = showing ? "password" : "text";
    toggleBtn.setAttribute("aria-pressed", showing ? "false" : "true");
    toggleBtn.setAttribute("aria-label", showing ? "Show password" : "Hide password");
    toggleBtn.textContent = showing ? "Show" : "Hide";
});
