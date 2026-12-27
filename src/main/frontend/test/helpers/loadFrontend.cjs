const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const { transformFileSync } = require('@babel/core');

const root = path.resolve(__dirname, '../../src');

// Справочники читаются из window при первом импорте. Отдельный кеш не даёт
// проектам и действиям из одного теста попасть в другой.
module.exports = function createLoader(window = {}) {
  const cache = new Map();
  function load(name, directory = root) {
    const base = path.resolve(directory, name);
    const file = require.resolve(base + (fs.existsSync(base + '.js') ? '.js' : '.jsx'));
    if (cache.has(file)) return cache.get(file);
    const exports = {};
    cache.set(file, exports);
    const { code } = transformFileSync(file, {
      configFile: false, babelrc: false,
      presets: [[require.resolve('@babel/preset-env'), { targets: { node: 'current' } }], require.resolve('@babel/preset-react')],
    });
    vm.runInNewContext(code, {
      window, URL, exports,
      require: key => key.startsWith('.') ? load(key, path.dirname(file)) : require(key),
    }, { filename: file });
    return exports;
  }
  return load;
};
