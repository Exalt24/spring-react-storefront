import '@testing-library/jest-dom/vitest'

// jsdom does not implement scrolling, and the router asks for it on every navigation.
window.scrollTo = () => {}
