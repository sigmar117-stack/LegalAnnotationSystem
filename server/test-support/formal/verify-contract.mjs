import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const root = new URL('../../../', import.meta.url);
const read = path => readFileSync(new URL(path, root), 'utf8');
const api = JSON.parse(read('docs/api/formal.openapi.json'));
const collection = JSON.parse(read('docs/api/formal.postman_collection.json'));
const controllers = [
  'formal/FormalTaskController.java',
  'formal/FormalWorkspaceController.java',
  'formal/FormalReviewController.java',
  'exchange/ExchangeController.java',
];
const byRoute = (method, path) => `${method.toUpperCase()} ${path.replace(/\{\w+\}/g, '{}')}`;
const actual = controllers.flatMap(file => {
  const source = read(`server/src/main/java/cn/edu/nju/legal/${file}`);
  const prefix = source.match(/@RequestMapping\("([^"]+)"\)/)[1];
  return [...source.matchAll(/@(Get|Post|Put|Patch|Delete)Mapping\((?:value\s*=\s*)?"([^"]+)"/g)]
    .map(([, method, path]) => byRoute(method, prefix + path));
});
assert.equal(actual.length, 29);
assert.equal(new Set(actual).size, actual.length);

const documented = [];
const operationIds = new Set();
for (const [path, methods] of Object.entries(api.paths)) {
  for (const [method, operation] of Object.entries(methods)) {
    documented.push(byRoute(method, path));
    assert.ok(!operationIds.has(operation.operationId), `Duplicate operation ${operation.operationId}`);
    operationIds.add(operation.operationId);
    const names = [...path.matchAll(/\{(\w+)\}/g)].map(match => match[1]).sort();
    const parameters = operation.parameters.filter(p => p.in === 'path');
    assert.deepEqual(parameters.map(p => p.name).sort(), names);
    assert.ok(parameters.every(p => p.required));
    assert.ok(operation.responses['200']);
  }
}
assert.deepEqual(documented.sort(), [...actual].sort());

function checkReferences(value) {
  if (!value || typeof value !== 'object') return;
  if (value.$ref) {
    assert.ok(value.$ref.startsWith('#/'), `External reference ${value.$ref}`);
    const target = value.$ref.slice(2).split('/').reduce((node, key) => node?.[key], api);
    assert.ok(target, `Missing reference ${value.$ref}`);
  }
  for (const child of Object.values(value)) checkReferences(child);
}
checkReferences(api);

const testRoutes = [];
for (const folder of collection.item) {
  for (const item of folder.item) {
    const { method, url, body } = item.request;
    const path = '/' + url.path.join('/').replace(/\{\{(\w+)\}\}/g, '{$1}');
    testRoutes.push(byRoute(method, path));
    const operation = api.paths[path][method.toLowerCase()];
    assert.equal(Boolean(body), Boolean(operation.requestBody), item.name);
    if (body?.mode === 'formdata') assert.ok(operation.requestBody.content['multipart/form-data']);
    if (body?.mode === 'raw') assert.ok(operation.requestBody.content['application/json']);
    assert.ok(item.event.some(event => event.listen === 'test'));
    for (const { script } of item.event) new Function('pm', script.exec.join('\n'));
    for (const param of operation.parameters.filter(p => p.in === 'query' && p.required)) {
      assert.ok(url.query.some(p => p.key === param.name && !p.disabled));
    }
  }
}
assert.deepEqual(testRoutes.sort(), [...actual].sort());
console.log('PASS: 29 unique Spring MVC routes, OpenAPI paths/references and Postman requests/test scripts agree');
