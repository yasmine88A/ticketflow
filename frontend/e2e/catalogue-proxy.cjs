// Local test relay. It keeps the catalogue database open while its MCP link is unavailable.
const { createServer, get } = require('node:http');
const { existsSync } = require('node:fs');
const path = require('node:path');

const dataDirectory = process.argv[2];
if (!dataDirectory) throw new Error('Précisez le dossier de données réservé à la recette FR-015.');
const outage = path.resolve(dataDirectory, 'catalogue.offline');

createServer((request, response) => {
  if (request.method !== 'GET' || !/^\/api\/v1\/events(?:\/(?:search|[1-9]\d*))?(?:\?.*)?$/.test(request.url ?? '')) {
    response.writeHead(404).end();
    return;
  }
  if (existsSync(outage)) {
    response.writeHead(503).end();
    return;
  }
  const upstream = get({ hostname: '127.0.0.1', port: 8082, path: request.url, timeout: 3000 }, result => {
    response.writeHead(result.statusCode, { 'Content-Type': 'application/json' });
    result.pipe(response);
    result.on('error', () => response.destroy());
  });
  upstream.on('timeout', () => upstream.destroy());
  upstream.on('error', () => {
    if (!response.headersSent) response.writeHead(503).end();
    else response.destroy();
  });
}).listen(8089, '127.0.0.1', () => console.log('Relais de recette du catalogue prêt sur 127.0.0.1:8089.'));
