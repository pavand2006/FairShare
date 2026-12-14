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
