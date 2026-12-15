import { HttpsError } from "firebase-functions/v2/https";

// not a member and no such household give the same answer so probing cannot reveal which
// households exist
export const unauthenticated = () => new HttpsError("unauthenticated", "Sign-in required.");
export const denied = (why = "Not permitted.") => new HttpsError("permission-denied", why);
export const invalid = (why: string) => new HttpsError("invalid-argument", why);
export const conflict = (why: string) => new HttpsError("failed-precondition", why);
export const notFound = (what: string) => new HttpsError("not-found", `${what} not found.`);
export const tooMany = (why: string) => new HttpsError("resource-exhausted", why);
