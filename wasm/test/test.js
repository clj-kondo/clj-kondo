const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');

const target = path.join(__dirname, '../target');

async function loaded() {
  require(path.join(target, 'dist/clj-kondo.js'));
  for (let i = 0; i < 1000 && !globalThis.cljKondo; i++) {
    await new Promise((resolve) => setTimeout(resolve, 10));
  }
  assert(globalThis.cljKondo, 'clj-kondo.js defines cljKondo');
}

const messages = (code, opts) => cljKondo.lint(code, opts).findings.map((f) => f.message);

function testLint() {
  assert.deepEqual(messages('(inc "a")'), ['Expected: number, received: string.']);
  assert.deepEqual(messages('(inc "a")', {config: '{:linters {:type-mismatch {:level :off}}}'}), []);
  assert.deepEqual(messages('(fn [x] (js/foo x))', {lang: 'cljs'}), []);
  assert.match(cljKondo.lint('1', {config: '{'}).error, /EOF/);
}

function testFindingsEqualJvm() {
  const expected = JSON.parse(fs.readFileSync(path.join(target, 'expected.json'), 'utf8'));
  const different = expected.filter(({file, lang, result}) => {
    const actual = cljKondo.lint(fs.readFileSync(file, 'utf8'), {lang});
    try {
      assert.deepEqual([actual.findings, actual.error], [result.findings, result.error]);
    } catch (e) {
      console.error(file, e.message.slice(0, 1000));
      return true;
    }
  });
  console.log(`${expected.length - different.length} of ${expected.length} files have the same findings as on the JVM`);
  assert.equal(different.length, 0);
}

loaded().then(() => {
  testLint();
  testFindingsEqualJvm();
}).catch((e) => {
  console.error(e);
  process.exit(1);
});
