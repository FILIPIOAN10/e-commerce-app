import axios from "axios";
import { currentLang, langPath } from "../utils/languagePath";
import { removeKey } from "../utils/safeStorage";
import { BACKEND_URL } from "../utils/backendUrl";

const api = axios.create({
    baseURL: `${BACKEND_URL}/api`,
    withCredentials: true,
});

const readCsrfToken = () =>
    document.cookie
        .split("; ")
        .find(row => row.startsWith("XSRF-TOKEN="))
        ?.split("=")[1];

// Sign-in is CSRF-exempt — there is no token to send before you have a session
// — so logging in does not leave one behind either. The cookie appears only
// once a request has passed through the CSRF filter, which made the first
// state-changing call of a fresh session fail with 403 and every call after it
// succeed. /public/csrf exists to mint that cookie; one in-flight priming
// request is shared, so six parallel writes do not fetch six tokens.
let priming = null;
const primeCsrfToken = () => {
    priming = priming
        || api.get("/public/csrf").catch(() => {}).finally(() => { priming = null; });
    return priming;
};

const SAFE_METHODS = new Set(["get", "head", "options"]);

api.interceptors.request.use(async (config) => {
    config.headers = config.headers || {};

    config.headers["Accept-Language"] = currentLang();

    let csrfToken = readCsrfToken();

    // Only writes need the header, and only when we have nothing — priming on
    // every request would double the traffic for no gain.
    if (!csrfToken && !SAFE_METHODS.has((config.method || "get").toLowerCase())) {
        await primeCsrfToken();
        csrfToken = readCsrfToken();
    }

    if (csrfToken) {
        config.headers["X-XSRF-TOKEN"] = csrfToken;
    }

    return config;
});

// One in-flight rotation shared by every request that 401s at the same moment.
// Without this, a page firing six parallel calls would trigger six rotations and
// five of them would lose the race against the newly issued refresh token.
let refreshing = null;

const signOutAndRedirect = () => {
    removeKey("auth");
    const loginPath = langPath("/login");
    if (window.location.pathname !== loginPath) {
        window.location.assign(loginPath);
    }
};

api.interceptors.response.use(
    (response) => response,
    async (error) => {
        const status = error?.response?.status;
        const original = error?.config;
        const requestUrl = original?.url || "";

        // Routes that legitimately answer 401 and must never trigger a refresh —
        // /auth/refresh included, or a failed rotation would recurse.
        const isPublicAuthRequest =
            requestUrl.includes("/auth/signin") ||
            requestUrl.includes("/auth/signup") ||
            requestUrl.includes("/auth/signout") ||
            requestUrl.includes("/auth/refresh") ||
            requestUrl.includes("/auth/public/") ||
            requestUrl.includes("/auth/forgot-password") ||
            requestUrl.includes("/auth/reset-password");

        if (status !== 401 || isPublicAuthRequest || !original || original._retried) {
            return Promise.reject(error);
        }

        // The access token lasts 15 minutes, the refresh cookie 7 days. Rotate
        // and replay rather than throwing the customer back to the login page
        // mid-checkout; only a failed rotation means the session is really over.
        original._retried = true;
        try {
            refreshing = refreshing || api.post("/auth/refresh").finally(() => {
                refreshing = null;
            });
            await refreshing;
            return api(original);
        } catch {
            signOutAndRedirect();
            return Promise.reject(error);
        }
    }
)

export default api;