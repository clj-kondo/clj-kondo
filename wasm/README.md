# clj-kondo in WebAssembly

This directory builds clj-kondo for the browser and Node.js with GraalVM Web Image.
Web Image and this build are experimental.

## Building

To build, install [babashka](https://babashka.org), [Binaryen](https://github.com/WebAssembly/binaryen) and Oracle GraalVM 25.1 or later.
Then run these commands from the root of the repository:

```bash
export GRAALVM_HOME=/path/to/graalvm
bb wasm
```

The files `clj-kondo.js`, `clj-kondo.js.wasm` and `index.html` are written to `wasm/target/dist`.

To try the example page, serve that directory and open http://localhost:8000:

```bash
python3 -m http.server --directory wasm/target/dist
```

## Using a web worker

To lint without blocking the page, load `clj-kondo.js` as a worker.
Send code after the worker posts `{ready: true}`:

```javascript
const worker = new Worker('clj-kondo.js');
worker.onmessage = ({data}) => {
  if (data.ready) {
    worker.postMessage({id: 1, code: '(inc "a")', lang: 'clj', config: '{}'});
  } else {
    console.log(data.id, data.result.findings);
  }
};
```

## Calling the function

To lint in the page or in Node.js, load `clj-kondo.js` as a script.
It defines `cljKondo` when the WebAssembly file is loaded:

```javascript
cljKondo.lint('(inc "a")', {lang: 'clj', config: '{:linters {:type-mismatch {:level :warning}}}'});
```

The option `lang` is `clj`, `cljs`, `cljc` or `edn`, and is `clj` by default.
The option `config` is a clj-kondo config as an EDN string.
The result is an object with `findings` and `summary`, or with `error`.

Node.js 22 needs the `--experimental-wasm-exnref` flag.

## Limits

- Hooks in the config are ignored.
- Each call lints one string. Vars from other namespaces are known only if they are in the built-in cache.
- Deeply nested forms return an `error`. The limit is about 50 levels in Node.js and 120 levels in a Chrome worker.

## Test

```bash
bb test:wasm
```

This compares the findings for the files in `src`, `parser` and `corpus` with the findings on the JVM without hooks.
