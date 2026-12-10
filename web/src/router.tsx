import { createMemoryHistory, createRootRoute, createRoute, createRouter, Outlet, stripSearchParams } from '@tanstack/react-router'

import App from './App'
import { DEFAULT_SEARCH, parseCatalogueSearch, type CatalogueSearch } from './lib/catalogue'

const rootRoute = createRootRoute({ component: Outlet })

// The catalogue's category, sort, search text and page live in the address, validated by one parser.
const catalogueRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/',
  // The router keeps every key from the address that the validator does not overwrite, so this returns all four.
  validateSearch: (raw) => parseCatalogueSearch(raw),
  // Values equal to the defaults are left out of the address, so a clean catalogue has a clean URL.
  // The cast is because this router version types a route's middlewares against the raw address, not the validated shape.
  search: { middlewares: [stripSearchParams<CatalogueSearch>(DEFAULT_SEARCH) as never] },
  component: App,
})

const routeTree = rootRoute.addChildren([catalogueRoute])

export function makeRouter(initialUrl?: string) {
  return createRouter({
    routeTree,
    ...(initialUrl ? { history: createMemoryHistory({ initialEntries: [initialUrl] }) } : {}),
  })
}

declare module '@tanstack/react-router' {
  interface Register {
    router: ReturnType<typeof makeRouter>
  }
}
