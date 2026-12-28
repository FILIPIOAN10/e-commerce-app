import { configureStore } from '@reduxjs/toolkit'
import { render } from '@testing-library/react'
import { Provider } from 'react-redux'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { LanguageContext } from '../../context/LanguageContext'
import { apiSlice } from '../../store/api/apiSlice'
import { authReducer } from '../../store/reducers/authReducer'
import { cartReducer } from '../../store/reducers/cartReducer'
import couponReducer from '../../store/reducers/couponReducer'
import { errorReducer } from '../../store/reducers/errorReducer'
import { paymentMethodReducer } from '../../store/reducers/paymentMethodReducer'

/** One page of the shop, with the real reducers behind it. */
export const renderPage = (path, element, entry, preloadedState = {}) => {
  const store = configureStore({
    reducer: {
      auth: authReducer,
      carts: cartReducer,
      coupon: couponReducer,
      errors: errorReducer,
      payment: paymentMethodReducer,
      [apiSlice.reducerPath]: apiSlice.reducer,
    },
    middleware: (defaults) => defaults().concat(apiSlice.middleware),
    preloadedState,
  })
  const view = render(
    <Provider store={store}>
      <MemoryRouter initialEntries={[entry]}>
        <Routes>
          <Route path={path} element={<LanguageContext.Provider value="en">{element}</LanguageContext.Provider>} />
          <Route path="*" element={<p>elsewhere</p>} />
        </Routes>
      </MemoryRouter>
    </Provider>
  )
  return { store, ...view }
}
