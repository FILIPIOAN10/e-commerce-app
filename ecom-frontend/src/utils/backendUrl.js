/**
 * The backend's origin, without a path: every caller adds its own (/api, /images,
 * /oauth2). Empty means "the origin this page came from", which is how the shop
 * runs behind nginx — so only a variable that is not set at all falls back to the
 * development server.
 *
 * A trailing /api is dropped because the documented production value used to be
 * "/api", and every request then went to /api/api.
 */
export const toOrigin = (configured) =>
  (configured ?? "http://localhost:8080").replace(/\/+$/, "").replace(/\/api$/, "");

export const BACKEND_URL = toOrigin(import.meta.env.VITE_BACK_END_URL);
