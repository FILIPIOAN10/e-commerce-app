import { useEffect, useState } from "react";
import { useForm } from "react-hook-form";
import { useNavigate, useSearchParams } from "react-router-dom";
import LangLink from "../shared/LangLink";
import { useLanguage } from "../../context/LanguageContext";
import { AiOutlineLogin } from "react-icons/ai";
import InputField from "../shared/InputField";
import { useDispatch } from "react-redux";
import { authenticateSignInUser } from "../../store/actions";
import toast from "react-hot-toast";
import Spinners from "../shared/Spinners";
import { FaGithub } from "react-icons/fa"; 
import { FcGoogle } from "react-icons/fc";
import Verify2FALogin from "./Verify2FALogin";
import { writeJson } from "../../utils/safeStorage";
import { BACKEND_URL } from "../../utils/backendUrl";
import api from "../../api/api";


const LogIn = () => {

    const navigate = useNavigate();
    const [searchParams] = useSearchParams();
    const socialLoginFailed = searchParams.get("error") === "oauth2";
    const lang = useLanguage();
    const [loader,setLoader]= useState(false);
    const [needs2FA, setNeeds2FA] = useState(false);
    const [temp2FAToken, setTemp2FAToken] = useState(null);
    const [loginEmail, setLoginEmail] = useState(null);
    const [socialLogins, setSocialLogins] = useState([]);
    const dispatch = useDispatch();

    // Only the ones the shop has keys for. Without an answer none is offered:
    // the form above works without them.
    useEffect(() => {
        let isMounted = true;
        api.get("/public/auth-providers")
            .then(({ data }) => { if (isMounted) setSocialLogins(data); })
            .catch(() => {});
        return () => { isMounted = false; };
    }, []);

    const {
        register,
        handleSubmit,
        reset,
        formState:{errors},

    } = useForm({
        mode:"onTouched",
    });

    const loginHandler = async (data) => {
        dispatch(authenticateSignInUser(
            data,
            toast,
            reset,
            navigate,
            setLoader,
            setNeeds2FA,
            setTemp2FAToken,
            setLoginEmail
        ));
    };

            const handle2FASuccess = (authData) => {
                writeJson("auth", authData);
                dispatch({ type: "LOGIN_USER", payload: authData });
                toast.success("Login Success");
                setNeeds2FA(false);
                setTemp2FAToken(null);
                setLoginEmail(null);
                reset();
                navigate(`/${lang}`);
            };
    return (
        <div className="min-h-[calc(100vh-64px)] flex justify-center items-center dark:bg-gray-950">

            <form
                onSubmit={handleSubmit(loginHandler)}
                className="sm:w-112.5 w-90 shadow-custom py-8 sm:px-8 px-4 rounded-md dark:bg-gray-800 dark:text-white"
            >

                {/* HEADER */}
                <div className="flex flex-col items-center justify-center space-y-4">
                    <AiOutlineLogin className="text-slate-800 text-5xl dark:text-white" />
                    <h1 className="text-slate-800 text-center font-montserrat lg:text-3xl text-2xl font-bold dark:text-white">
                        Login Here
                    </h1>
                </div>

                <hr className="mt-2 mb-5 text-black dark:border-gray-600" />

                {socialLoginFailed && (
                    <p role="alert" className="mb-4 text-sm text-center text-red-600 dark:text-red-400">
                        We could not sign you in that way. Check that your email address is
                        verified with the provider, or log in with your password.
                    </p>
                )}

                {/* INPUTS */}
                <div className="flex flex-col gap-3">
                    <InputField
                        label="UserName"
                        required
                        id="username"
                        type="text"
                        message="*UserName is required"
                        placeHolder="Enter your username"
                        register={register}
                        errors={errors}
                    />

                    <InputField
                        label="Password"
                        required
                        id="password"
                        type="password"
                        message="*Password is required"
                        placeHolder="Enter your password"
                        register={register}
                        errors={errors}
                    />
                </div>

                {/* LOGIN BUTTON */}
                <button
                    disabled={loader}
                    className="bg-button-gradient flex gap-2 items-center justify-center font-semibold text-white w-full py-2 hover:text-slate-400 transition-colors duration-100 rounded-sm my-3"
                    type="submit"
                >
                    {loader ? (
                        <>
                            <Spinners /> Loading...
                        </>
                    ) : (
                        <>Login</>
                    )}
                </button>

                {/* FORGOT PASSWORD */}
                <div className="text-right mt-1">
                    <LangLink
                        to="/forgot-password"
                        className="text-sm text-blue-600 hover:underline font-medium"
                    >
                        Forgot Password?
                    </LangLink>
                </div>

                {/* OAUTH SECTION */}
                <div className="flex flex-col gap-2 mt-2">

                    {socialLogins.includes("github") && <a
                        href={`${BACKEND_URL}/oauth2/authorization/github`}
                        className="w-full flex items-center justify-center gap-2 bg-black text-white py-2 rounded-md hover:opacity-80 transition font-medium"
                    >
                        <FaGithub className="text-xl" />
                        <span>Login with GitHub</span>
                    </a>}

                    {socialLogins.includes("google") && <a
                        href={`${BACKEND_URL}/oauth2/authorization/google`}
                        className="w-full flex items-center justify-center gap-2 bg-red-500 text-white py-2 rounded-md hover:opacity-80 transition font-medium"
                    >
                        {/* Adăugăm un fundal alb mic rotund în spatele iconiței Google dacă vrei să se vadă perfect pe roșu, sau o lăsăm simplă */}
                        <div className="bg-white p-0.5 rounded-full flex items-center justify-center">
                            <FcGoogle className="text-lg" />
                        </div>
                        <span>Login with Google</span>
                    </a>}

                </div>

                {/* REGISTER */}
                <p className="text-center text-sm text-slate-700 dark:text-gray-300 mt-6">
                    Don't have an account?{" "}
                    <LangLink
                        className="font-semibold underline hover:text-black dark:hover:text-white"
                        to="/register"
                    >
                        SignUp
                    </LangLink>
                </p>

            </form>

            {/* 2FA VERIFICATION MODAL */}
            {needs2FA && temp2FAToken && (
                <Verify2FALogin
                    jwtToken={temp2FAToken}
                    email={loginEmail}
                    onVerifySuccess={handle2FASuccess}
                    onCancel={() => {
                        setNeeds2FA(false);
                        setTemp2FAToken(null);
                        setLoginEmail(null);
                    }}
                />
            )}
        </div>
    );
}
export default LogIn;