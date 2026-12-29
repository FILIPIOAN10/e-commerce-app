import { configureStore } from '@reduxjs/toolkit'
import { render } from '@testing-library/react'
import { Provider } from 'react-redux'
import { HelmetProvider } from 'react-helmet-async'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom'
import { LanguageContext } from '../../context/LanguageContext'
import { apiSlice } from '../../store/api/apiSlice'
import { authReducer } from '../../store/reducers/authReducer'
import { cartReducer } from '../../store/reducers/cartReducer'
import couponReducer from '../../store/reducers/couponReducer'
import { errorReducer } from '../../store/reducers/errorReducer'
import { paymentMethodReducer } from '../../store/reducers/paymentMethodReducer'
import { productReducer } from '../../store/reducers/ProductReducer'
import wishlistReducer from '../../store/reducers/wishlistReducer'

/** One page of the shop, with the real reducers behind it. `address()` is what the address bar would say. */
export const renderPage = (path, element, entry, preloadedState = {}) => {
  const store = configureStore({
    reducer: {
      auth: authReducer,
      carts: cartReducer,
      coupon: couponReducer,
      errors: errorReducer,
      payment: paymentMethodReducer,
      products: productReducer,
      wishlist: wishlistReducer,
      [apiSlice.reducerPath]: apiSlice.reducer,
    },
    middleware: (defaults) => defaults().concat(apiSlice.middleware),
    preloadedState,
  })
  let address
  const AddressBar = () => {
    const { pathname, search } = useLocation()
    address = pathname + search
    return null
  }
  const view = render(
    <Provider store={store}>
      <HelmetProvider>
      <MemoryRouter initialEntries={[entry]}>
        <Routes>
          <Route path={path} element={<LanguageContext.Provider value="en">{element}</LanguageContext.Provider>} />
          <Route path="*" element={<p>elsewhere</p>} />
        </Routes>
        <AddressBar />
      </MemoryRouter>
      </HelmetProvider>
    </Provider>
  )
  return { store, address: () => address, ...view }
}
