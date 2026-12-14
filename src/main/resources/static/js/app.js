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

document.addEventListener("DOMContentLoaded", () => {
    const copyBtn = document.getElementById("copy-invite-btn");
    if (!copyBtn) {
        return;
    }

    copyBtn.addEventListener("click", async () => {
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

document.addEventListener("DOMContentLoaded", () => {
    document.querySelectorAll("form[data-confirm]").forEach((form) => {
        form.addEventListener("submit", (event) => {
            const message = form.getAttribute("data-confirm");
            if (message && !window.confirm(message)) {
                event.preventDefault();
            }
        });
    });
});
