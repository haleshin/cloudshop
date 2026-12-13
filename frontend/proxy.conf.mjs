// Laptop only: lets `ng serve` call the cloud API without a CORS change.
//
//   CLOUDSHOP_API_URL=https://<api fqdn> npx ng serve --proxy-config proxy.conf.mjs
//
// with "apiBaseUrl": "" in your local public/config.json (see CLAUDE.md, never committed).
// The browser then calls localhost:4200/api/..., and the dev server forwards it.
// The API's CORS allows only the Static Web Apps origin, so the browser's Origin header
// (http://localhost:4200) is removed: the API sees a plain server-to-server call.
// No value lives in this file.

const target = process.env.CLOUDSHOP_API_URL;
if (!target) {
  throw new Error(
    'Set CLOUDSHOP_API_URL to the API URL, e.g. https://ca-cloudshop-api.<...>.azurecontainerapps.io',
  );
}

const entry = {
  target,
  changeOrigin: true,
  secure: true,
  configure: (proxy) => {
    proxy.on('proxyReq', (proxyReq) => proxyReq.removeHeader('origin'));
  },
};

export default {
  '/api': entry,
  '/health': entry,
};
