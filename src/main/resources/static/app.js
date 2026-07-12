const state = {
    authMode: "login",
    jobType: "LOG",
    token: localStorage.getItem("scheduler.token") || "",
    user: JSON.parse(localStorage.getItem("scheduler.user") || "null"),
    selectedJobId: null
};

const $ = (selector) => document.querySelector(selector);
const $$ = (selector) => [...document.querySelectorAll(selector)];

const els = {
    authForm: $("#authForm"),
    authState: $("#authState"),
    authSubmitText: $("#authSubmitText"),
    currentUser: $("#currentUser"),
    email: $("#email"),
    username: $("#username"),
    password: $("#password"),
    userBox: $("#userBox"),
    logoutButton: $("#logoutButton"),
    refreshButton: $("#refreshButton"),
    statusCounts: $("#statusCounts"),
    handlerList: $("#handlerList"),
    jobForm: $("#jobForm"),
    logFields: $("#logFields"),
    httpFields: $("#httpFields"),
    jobsList: $("#jobsList"),
    jobCount: $("#jobCount"),
    historyList: $("#historyList"),
    historyTitle: $("#historyTitle"),
    toast: $("#toast")
};

function showToast(message, isError = false) {
    els.toast.textContent = message;
    els.toast.style.color = isError ? "var(--danger)" : "var(--muted)";
}

function escapeHtml(value) {
    return String(value ?? "")
        .replaceAll("&", "&amp;")
        .replaceAll("<", "&lt;")
        .replaceAll(">", "&gt;")
        .replaceAll("\"", "&quot;")
        .replaceAll("'", "&#039;");
}

function formatDate(value) {
    if (!value) return "now";
    return new Intl.DateTimeFormat(undefined, {
        dateStyle: "medium",
        timeStyle: "short"
    }).format(new Date(value));
}

function authHeaders() {
    return state.token ? { Authorization: `Bearer ${state.token}` } : {};
}

async function api(path, options = {}) {
    const response = await fetch(path, {
        ...options,
        headers: {
            "Content-Type": "application/json",
            ...authHeaders(),
            ...(options.headers || {})
        }
    });

    const text = await response.text();
    const body = text ? JSON.parse(text) : null;

    if (!response.ok) {
        const message = body?.message || body?.error || response.statusText;
        throw new Error(message);
    }

    return body;
}

function setAuthMode(mode) {
    state.authMode = mode;
    $$("[data-auth-tab]").forEach((button) => {
        button.classList.toggle("active", button.dataset.authTab === mode);
    });
    $$(".register-only").forEach((node) => node.classList.toggle("hidden", mode !== "register"));
    els.email.required = mode === "register";
    els.authSubmitText.textContent = mode === "register" ? "Create account" : "Login";
}

function setJobType(type) {
    state.jobType = type;
    $$("[data-job-type]").forEach((button) => {
        button.classList.toggle("active", button.dataset.jobType === type);
    });
    els.logFields.classList.toggle("hidden", type !== "LOG");
    els.httpFields.classList.toggle("hidden", type !== "HTTP_CALL");
}

function syncAuthUi() {
    const signedIn = Boolean(state.token);
    els.authState.textContent = signedIn ? "Signed in" : "Signed out";
    els.authState.className = `pill ${signedIn ? "ok" : "neutral"}`;
    els.userBox.classList.toggle("hidden", !signedIn);
    els.currentUser.textContent = state.user?.username || "-";
}

async function handleAuth(event) {
    event.preventDefault();
    const payload = {
        username: els.username.value.trim(),
        password: els.password.value
    };

    if (state.authMode === "register") {
        payload.email = els.email.value.trim();
    }

    try {
        const data = await api(`/api/auth/${state.authMode}`, {
            method: "POST",
            body: JSON.stringify(payload)
        });
        state.token = data.token;
        state.user = data.user;
        localStorage.setItem("scheduler.token", state.token);
        localStorage.setItem("scheduler.user", JSON.stringify(state.user));
        syncAuthUi();
        showToast("Signed in.");
        await refreshDashboard();
    } catch (error) {
        showToast(error.message, true);
    }
}

function logout() {
    state.token = "";
    state.user = null;
    state.selectedJobId = null;
    localStorage.removeItem("scheduler.token");
    localStorage.removeItem("scheduler.user");
    syncAuthUi();
    renderJobs([]);
    renderStats(null);
    renderHistory([]);
    showToast("Signed out.");
}

function buildPayload() {
    if (state.jobType === "LOG") {
        return { message: $("#logMessage").value.trim() || "hello world" };
    }

    const payload = {
        url: $("#httpUrl").value.trim(),
        method: $("#httpMethod").value
    };

    const bodyText = $("#httpBody").value.trim();
    if (bodyText) {
        payload.body = JSON.parse(bodyText);
    }

    return payload;
}

function localDateTimeToIso(value) {
    if (!value) return null;
    return new Date(value).toISOString();
}

async function handleCreateJob(event) {
    event.preventDefault();

    try {
        const request = {
            name: $("#jobName").value.trim(),
            description: $("#description").value.trim() || null,
            jobType: state.jobType,
            payload: buildPayload(),
            scheduledAt: localDateTimeToIso($("#scheduledAt").value),
            maxAttempts: Number($("#maxAttempts").value || 3),
            retryDelaySec: Number($("#retryDelaySec").value || 10)
        };

        await api("/api/jobs", {
            method: "POST",
            body: JSON.stringify(request)
        });
        els.jobForm.reset();
        $("#maxAttempts").value = 3;
        $("#retryDelaySec").value = 10;
        showToast("Job created.");
        await refreshDashboard();
    } catch (error) {
        showToast(error.message, true);
    }
}

function renderStats(stats) {
    const jobsByStatus = stats?.jobsByStatus || {};
    const statuses = ["PENDING", "RUNNING", "SUCCESS", "FAILED", "DLQ", "CANCELLED"];
    els.statusCounts.innerHTML = statuses.map((status) => `
        <div class="count-card">
            <span class="muted">${status}</span>
            <strong>${jobsByStatus[status] ?? 0}</strong>
        </div>
    `).join("");

    const handlers = [...(stats?.handlers || [])].sort();
    els.handlerList.innerHTML = handlers.length
        ? handlers.map((handler) => `<span class="pill neutral">${escapeHtml(handler)}</span>`).join("")
        : `<span class="muted">Sign in to load handlers.</span>`;
}

function renderJobs(jobs) {
    els.jobCount.textContent = `${jobs.length} job${jobs.length === 1 ? "" : "s"}`;

    if (!jobs.length) {
        els.jobsList.innerHTML = `<div class="empty-state">No jobs yet.</div>`;
        return;
    }

    els.jobsList.innerHTML = jobs.map((job) => `
        <article class="job-card">
            <div class="job-card-header">
                <div>
                    <h3>${escapeHtml(job.name)}</h3>
                    <span class="muted">${escapeHtml(job.description || job.jobType)}</span>
                </div>
                <span class="status ${job.status}">${job.status}</span>
            </div>
            <div class="job-meta">
                <span class="meta-chip">ID ${job.id}</span>
                <span class="meta-chip">${escapeHtml(job.jobType)}</span>
                <span class="meta-chip">Attempts ${job.attemptCount}/${job.maxAttempts}</span>
                <span class="meta-chip">Run ${formatDate(job.scheduledAt)}</span>
            </div>
            <pre class="payload">${escapeHtml(JSON.stringify(job.payload || {}, null, 2))}</pre>
            <div class="job-actions">
                <button type="button" data-action="history" data-id="${job.id}">History</button>
                <button type="button" data-action="run" data-id="${job.id}">Run now</button>
                <button type="button" data-action="cancel" data-id="${job.id}">Cancel</button>
                <button type="button" class="danger" data-action="delete" data-id="${job.id}">Delete</button>
            </div>
        </article>
    `).join("");
}

function renderHistory(items) {
    if (!state.selectedJobId) {
        els.historyTitle.textContent = "Select a job";
        els.historyList.className = "history-list empty-state";
        els.historyList.textContent = "No job selected.";
        return;
    }

    els.historyTitle.textContent = `Job ${state.selectedJobId}`;

    if (!items.length) {
        els.historyList.className = "history-list empty-state";
        els.historyList.textContent = "No executions recorded yet.";
        return;
    }

    els.historyList.className = "history-list";
    els.historyList.innerHTML = items.map((item) => `
        <div class="history-row">
            <div>
                <span class="status ${item.status}">${item.status}</span>
                <p>Attempt ${item.attemptNumber} by ${escapeHtml(item.workerId || "worker")}</p>
                <p>${formatDate(item.startedAt)} - ${item.durationMs ?? 0} ms</p>
                ${item.errorMessage ? `<p>${escapeHtml(item.errorMessage)}</p>` : ""}
            </div>
        </div>
    `).join("");
}

async function refreshDashboard() {
    if (!state.token) {
        renderStats(null);
        renderJobs([]);
        return;
    }

    try {
        const [stats, jobsPage] = await Promise.all([
            api("/api/stats"),
            api("/api/jobs?size=50")
        ]);
        renderStats(stats);
        renderJobs(jobsPage.content || []);

        if (state.selectedJobId) {
            await loadHistory(state.selectedJobId);
        }
    } catch (error) {
        showToast(error.message, true);
    }
}

async function loadHistory(jobId) {
    state.selectedJobId = jobId;
    try {
        const page = await api(`/api/jobs/${jobId}/history?size=20`);
        renderHistory(page.content || []);
    } catch (error) {
        showToast(error.message, true);
    }
}

async function handleJobAction(event) {
    const button = event.target.closest("button[data-action]");
    if (!button) return;

    const id = button.dataset.id;
    const action = button.dataset.action;

    try {
        if (action === "history") {
            await loadHistory(id);
            return;
        }

        if (action === "delete") {
            await api(`/api/jobs/${id}`, { method: "DELETE" });
            if (String(state.selectedJobId) === String(id)) {
                state.selectedJobId = null;
                renderHistory([]);
            }
            showToast("Job deleted.");
        } else {
            await api(`/api/jobs/${id}/${action}`, { method: "POST" });
            showToast(action === "run" ? "Job queued." : "Job cancelled.");
        }

        await refreshDashboard();
    } catch (error) {
        showToast(error.message, true);
    }
}

$$("[data-auth-tab]").forEach((button) => {
    button.addEventListener("click", () => setAuthMode(button.dataset.authTab));
});

$$("[data-job-type]").forEach((button) => {
    button.addEventListener("click", () => setJobType(button.dataset.jobType));
});

els.authForm.addEventListener("submit", handleAuth);
els.jobForm.addEventListener("submit", handleCreateJob);
els.logoutButton.addEventListener("click", logout);
els.refreshButton.addEventListener("click", refreshDashboard);
els.jobsList.addEventListener("click", handleJobAction);

setAuthMode(state.authMode);
setJobType(state.jobType);
syncAuthUi();
renderStats(null);
refreshDashboard();
