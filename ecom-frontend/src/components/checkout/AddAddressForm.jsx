import React, { useEffect, useState } from 'react'
import InputField from '../shared/InputField';
import SelectField from '../shared/SelectField'; 
import { useForm, useWatch } from 'react-hook-form';
import { FaAddressCard } from 'react-icons/fa';
import { useDispatch, useSelector } from 'react-redux';
import toast from 'react-hot-toast';
import { addUpdateUserAddress } from '../../store/actions';
import Spinners from "../shared/Spinners";
import api from '../../api/api';

// Countries and states only, and imported by their deep paths on purpose.
//
// `country-state-city`'s barrel re-exports City, whose city.json is 7.9 MB — 92%
// of the 8.7 MB chunk (2.3 MB gzipped) this form used to pull down the moment it
// opened. Importing the barrel drags that in even when City is never called,
// because the JSON is a static import of a module the barrel re-exports.
// country.json + state.json together are 635 KB, which is worth keeping local
// for instant dropdowns; cities now come from /api/public/geo/cities instead.
let countryStateModulePromise = null;
const loadCountryState = () => {
    if (!countryStateModulePromise) {
        countryStateModulePromise = Promise.all([
            import('country-state-city/lib/country'),
            import('country-state-city/lib/state'),
        ]).then(([country, state]) => ({
            Country: country.default,
            State: state.default,
        }));
    }
    return countryStateModulePromise;
};

const AddAddressForm = ({address, setOpenAddressModal}) => {
    const dispatch = useDispatch();
    const {btnLoader} = useSelector((state) => state.errors);

    const [countries, setCountries] = useState([]);
    // Each list with the choice it belongs to, so the regions of the previous
    // country are never offered, or saved, for the new one.
    const [loadedStates, setLoadedStates] = useState({});
    const [loadedCities, setLoadedCities] = useState({});
    
    const {
        register,
        handleSubmit,
        setValue,
        control, 
        formState:{errors},
    } = useForm({
        mode:"onTouched",
    });

    const selectedCountryName = useWatch({ control, name: "country" });
    const selectedStateName = useWatch({ control, name: "state" });

    // null while a list is on its way; empty when there is none to choose from.
    const states = loadedStates.country === selectedCountryName ? loadedStates.names : null;
    const cities = loadedCities.country === selectedCountryName && loadedCities.state === selectedStateName
        ? loadedCities.names
        : null;
    // Some countries have no regions, and the city list comes from the server.
    // A required list with nothing in it would leave the form impossible to save.
    const typeState = Boolean(selectedCountryName) && states?.length === 0;
    const typeCity = typeState || (Boolean(selectedStateName) && cities?.length === 0);

    const onSaveAddressHandler = async (data) => {
        dispatch(addUpdateUserAddress(
            data,
            toast,
            address?.addressId,
            setOpenAddressModal
        ));
    };

    // =========================================================================
    // MODIFICARE: FUNCȚIE PENTRU CONFIGURAREA VALIDĂRII DINAMICE A PINCODE-ULUI
    // =========================================================================
    const getPincodeValidationRules = () => {
        if (selectedCountryName === "Romania") {
            return {
                pattern: {
                    value: /^\d{6}$/,
                    message: "Codul poștal din România trebuie să aibă exact 6 cifre (ex: 400123)"
                }
            };
        }
        if (selectedCountryName === "United States") {
            return {
                pattern: {
                    value: /^\d{5}$/,
                    message: "Codul poștal din SUA trebuie să aibă exact 5 cifre (ex: 90210)"
                }
            };
        }
        // Pentru restul țărilor, lăsăm validarea standard fără un tipar strict de cifre
        return {};
    };

    useEffect(() => {
        let isMounted = true;
        loadCountryState().then(({ Country }) => {
            if (isMounted) {
                setCountries(Country.getAllCountries().map(c => c.name));
            }
        });
        return () => { isMounted = false; };
    }, []);

    useEffect(() => {
        if (!selectedCountryName) return;
        let isMounted = true;
        loadCountryState().then(({ Country, State }) => {
            if (!isMounted) return;
            const country = Country.getAllCountries().find(c => c.name === selectedCountryName);
            const names = country ? State.getStatesOfCountry(country.isoCode).map(s => s.name) : [];
            setLoadedStates({ country: selectedCountryName, names });
        });
        return () => { isMounted = false; };
    }, [selectedCountryName]);

    useEffect(() => {
        if (!selectedStateName || !selectedCountryName) return;
        let isMounted = true;
        loadCountryState().then(async ({ Country, State }) => {
            const country = Country.getAllCountries().find(c => c.name === selectedCountryName);
            const state = country && State.getStatesOfCountry(country.isoCode)
                .find(s => s.name === selectedStateName);
            if (!isMounted || !state) return;

            // The city list is the one piece too large to ship to the browser.
            // Codes rather than names, because they are stable and the backend
            // dataset is keyed on them.
            let names = [];
            try {
                const { data } = await api.get("/public/geo/cities", {
                    params: { country: country.isoCode, state: state.isoCode },
                });
                names = Array.isArray(data) ? data : [];
            } catch {
                // An unreachable lookup must not block the form: the city is typed.
            }
            if (isMounted) setLoadedCities({ country: selectedCountryName, state: selectedStateName, names });
        });
        return () => { isMounted = false; };
    }, [selectedStateName, selectedCountryName]);

    // Each of the three once its list is on the page, not before: a <select> ignores
    // a value it has no option for, so a saved address had to be chosen again.
    useEffect(() => {
        if (address?.addressId && countries.length > 0) setValue("country", address.country);
    }, [countries, address, setValue]);

    useEffect(() => {
        const saved = address?.addressId && address.country === loadedStates.country;
        setValue("state", saved ? address.state : "");
        setValue("city", saved && !loadedStates.names?.length ? address.city : "");
    }, [loadedStates, address, setValue]);

    useEffect(() => {
        const saved = address?.addressId && address.country === loadedCities.country
            && address.state === loadedCities.state;
        setValue("city", saved ? address.city : "");
    }, [loadedCities, address, setValue]);

    useEffect(() => {
        if (address?.addressId) {
            setValue("buildingName", address.buildingName);
            setValue("street", address.street);
            setValue("pincode", address.pincode);
        }
    }, [address, setValue]);

    return (
        <div className="">
            <form onSubmit={handleSubmit(onSaveAddressHandler)} className="">
                <div className="flex justify-center items-center mb-4 font-semibold text-2xl text-slate-800 dark:text-white py-2 px-4">
                    <FaAddressCard className="mr-2 text-2xl"/>
                    {!address?.addressId ? "Add Address" : "Update Address"}
                </div>
                
                <div className="flex flex-col gap-4">
                    <InputField
                        label="Building Name"
                        required
                        id="buildingName"
                        type="text"
                        message="*Building Name is required"
                        placeHolder="Enter Building Name"
                        min={5}
                        minLengthMessage="Building name trebuie sa aiba cel putin 5 caractere"
                        register={register}
                        errors={errors}
                    />

                    <SelectField
                        label="Country"
                        required
                        id="country"
                        options={countries}
                        placeholder="Select Country"
                        message="*Country is required"
                        register={register}
                        errors={errors}
                    />

                    {typeState ? (
                        <InputField
                            key="state-typed"
                            label="State / Region"
                            required
                            id="state"
                            type="text"
                            message="*State is required"
                            placeHolder="Enter State or Region"
                            register={register}
                            errors={errors}
                        />
                    ) : (
                        <SelectField
                            key="state-chosen"
                            label="State / Region"
                            required
                            id="state"
                            options={states ?? []}
                            placeholder="Select State"
                            message="*State is required"
                            disabled={!selectedCountryName}
                            register={register}
                            errors={errors}
                        />
                    )}

                    {typeCity ? (
                        <InputField
                            key="city-typed"
                            label="City"
                            required
                            id="city"
                            type="text"
                            message="*City is required"
                            placeHolder="Enter City"
                            register={register}
                            errors={errors}
                        />
                    ) : (
                        <SelectField
                            key="city-chosen"
                            label="City"
                            required
                            id="city"
                            options={cities ?? []}
                            placeholder="Select City"
                            message="*City is required"
                            disabled={!selectedStateName}
                            register={register}
                            errors={errors}
                        />
                    )}

                    <InputField
                        label="Street"
                        required
                        id="street"
                        type="text"
                        message="*Street is required"
                        placeHolder="Enter Street"
                        min={5}
                        minLengthMessage="Strada trebuie sa aiba cel putin 5 caractere"
                        register={register}
                        errors={errors}
                    />

                    <InputField
                        label="Pincode"
                        required
                        id="pincode"
                        type="text"
                        message="*Pincode is required"
                        placeHolder="Enter Pincode"
                        min={4}
                        minLengthMessage="Codul postal trebuie sa aiba cel putin 4 caractere"
                        register={(name, options) => register(name, { ...options, ...getPincodeValidationRules() })}
                        errors={errors}
                    />
                </div>

                <button
                    disabled={btnLoader}
                    className="text-white bg-custom-blue px-4 py-2 rounded-md mt-4 w-full font-semibold"
                    type="submit"
                >
                    {btnLoader ? (
                        <><Spinners/> Loading...</>
                    ) : (
                        <>Save Address</>
                    )}
                </button>
            </form>
        </div>
    );
}

export default AddAddressForm;