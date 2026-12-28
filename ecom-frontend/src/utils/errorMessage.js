/**
 * The text to show for a failed request. Most errors carry a `message`; a
 * validation error is a map of field to reason instead, and those used to be
 * swallowed by the generic fallback.
 */
export const errorMessage = (error, fallback) => {
    const data = error?.response?.data;
    if (data?.message) return data.message;
    const first = data && typeof data === "object" ? Object.values(data)[0] : null;
    return typeof first === "string" ? first : fallback;
};
