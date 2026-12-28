import { useEffect, useState } from "react";
import { useDispatch } from "react-redux";
import { useLangNavigate } from "../../hooks/useLangNavigate";
import { useLazyGetUserDetailsQuery } from "../../store/api/authApi";
import { writeJson } from "../../utils/safeStorage";
import Verify2FALogin from "../auth/Verify2FALogin";
import toast from "react-hot-toast";

// An account with 2FA arrives with a challenge instead of a session. It travels
// in the fragment, which is never sent to a server.
const readChallenge = () => new URLSearchParams(window.location.hash.slice(1)).get("challenge");

const OAuth2Redirect = () => {
    // Unprefixed, "/login" is read as language "login" and bounced to the home page.
    const navigate = useLangNavigate();
    const dispatch = useDispatch();
    const [challenge] = useState(readChallenge);
    const [trigger, { data, error, isSuccess, isError }] = useLazyGetUserDetailsQuery();

    useEffect(() => {
        if (challenge) {
            // Keep it out of the browser history.
            window.history.replaceState(window.history.state, "", window.location.pathname);
        } else {
            trigger();
        }
    }, [challenge, trigger]);

    useEffect(() => {
        if (isSuccess && data) {
            toast.success("Login successful!");
            navigate("/");
        }
        if (isError && error) {
            toast.error("Could not load user data.");
            navigate("/login");
        }
    }, [isSuccess, isError, data, error, navigate]);

    if (challenge) {
        return (
            <Verify2FALogin
                jwtToken={challenge}
                onVerifySuccess={(authData) => {
                    writeJson("auth", authData);
                    dispatch({ type: "LOGIN_USER", payload: authData });
                    toast.success("Login successful!");
                    navigate("/");
                }}
                onCancel={() => navigate("/login")}
            />
        );
    }

    return (
        <div className="min-h-[calc(100vh-64px)] flex justify-center items-center">
            <p className="text-slate-600 text-lg">Logging you in...</p>
        </div>
    );
};

export default OAuth2Redirect;
