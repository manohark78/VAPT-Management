# VAPT Management web app

React 18, TypeScript, Vite and Apache ECharts provide the dashboards, report views, uploads and remediation workflows. Spring Boot handles authentication, authorization, PostgreSQL and file generation.

## Run locally

Run commands from this directory. Use Node.js 24 or 26 with npm. The tests run TypeScript directly with Node. The project was checked with Node 26.

1. Start the web service on http://localhost:8080 using its README. Use the dev profile for local HTTP testing.
2. Install the locked dependencies on the first run or after a lockfile change.

   ```powershell
   npm ci
   npm run dev
   ```

3. Open [the development UI](http://localhost:3000) and sign in with an application account. Use the URL printed by Vite if port 3000 is busy.

[vite.config.ts](vite.config.ts) forwards `/api` and `/actuator` to port 8080 during development. If the API moves, update both targets and restart Vite. Keep API calls relative so session cookies and CSRF handling work. Keep database credentials and secrets out of the frontend.

## Test and build

| Command | Result |
| --- | --- |
| `npm test` | Runs the TypeScript tests under `tests/`. |
| `npx --no-install tsc --noEmit` | Checks TypeScript using the installed compiler. |
| `npm run build` | Checks TypeScript, builds `dist/` and replaces the service's generated HTML and assets. |
| `npm run preview` | Previews the compiled UI locally. The development API proxy is configured only for the dev server. |

### When both modules are available

Place `vapt-management-web-app` and `vapt-management-web-service` side by side. Run `npm run build` here before packaging the service. The [sync script](scripts/sync-backend-static.mjs) replaces `../vapt-management-web-service/src/main/resources/static/index.html` and the entire `static/assets/` directory. Keep hand-written files outside those generated paths. Repackage and restart the service to serve the new UI.

### When only the frontend is checked out

Use the following commands to build without creating a sibling service directory.

```powershell
npx --no-install tsc --noEmit
npx --no-install vite build
```

Publish the contents of `dist/` at the site root. Route `/api` to the service on the same origin. Use HTTPS in production. Keep management endpoints restricted. Alternatively, hand off `dist/index.html` and `dist/assets/` to the service build.

## Where to edit

| Area | Source |
| --- | --- |
| Application entry and navigation | [main.tsx](src/main.tsx), [app](src/app/) |
| Sign-in and accounts | [auth](src/features/auth/), [user](src/features/user/) |
| Report pages and Data columns | [ReportSectionPage.tsx](src/features/reports/ReportSectionPage.tsx), [reportColumns.ts](src/features/reports/reportColumns.ts) |
| Dashboard charts and report actions | [reports](src/features/reports/) |
| Inventory and mapping progress | [cmdb](src/features/cmdb/) |
| API requests and styling | [api](src/api/), [styles](src/styles/) |

PowerPoint slide content and Excel export columns are generated in the service. Changing a browser table alone will not change an exported file.

## Quick checks

- For a blank dashboard or failed login, check the service is running, inspect the request to `/api` and confirm the browser is using the intended origin.
- For an old UI on port 8080, rebuild the frontend and repackage the service. Port 3000 serves the development source.
- After navigation or permission changes, check Admin, scoped User and Executive sessions independently. The service enforces access to the underlying data.
