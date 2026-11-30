import { build } from 'esbuild';
import { cp, mkdir, readFile, readdir, rm, writeFile, open, rename } from 'node:fs/promises';
import { createHash } from 'node:crypto';
import { createRequire } from 'node:module';
import { dirname, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { createFrontendManifest, assertBuildInputsStable } from './frontend-manifest.mjs';
import { nativeBridge } from './native-bridge.mjs';

export const desktopRoot = resolve(dirname(fileURLToPath(import.meta.url)), '..');
export const webRoot = resolve(process.env.NYORA_WEB_DIR || resolve(desktopRoot, 'vendor/web'));
const require = createRequire(import.meta.url);

export async function buildFrontend() {
  const lockPath = resolve(desktopRoot, '.frontend-build.lock');
  let lock;
  const started = Date.now();
  while (!lock) {
    try {
      lock = await open(lockPath, 'wx');
      await lock.writeFile(String(process.pid));
    } catch (error) {
      if (error.code !== 'EEXIST') throw error;
      const pid = Number(await readFile(lockPath, 'utf8').catch(() => ''));
      if (pid > 0) {
        try { process.kill(pid, 0); }
        catch (check) { if (check.code === 'ESRCH') { await rm(lockPath, { force: true }); continue; } }
      }
      if (Date.now() - started > 30_000) throw new Error('Another frontend build still owns the output directory.');
      await new Promise((done) => setTimeout(done, 100));
    }
  }
  try { return await buildLockedFrontend(); }
  finally { await lock.close(); await rm(lockPath, { force: true }); }
}

async function buildLockedFrontend() {
  const source = resolve(webRoot, 'web');
  const stage = resolve(desktopRoot, '.frontend-stage');
  const stagedWeb = resolve(stage, 'web');
  const stagedOverlay = resolve(stage, 'frontend');
  const stagedScripts = resolve(stage, 'scripts');
  const out = resolve(stage, 'output');
  const finalOut = resolve(desktopRoot, 'dist');
  await readFile(resolve(source, 'vendor/ort/ort.min.mjs')).catch(() => {
    throw new Error(`Missing ${source}/vendor/ort/ort.min.mjs. Fetch ORT in the shared Nyora Web checkout before building.`);
  });
  await rm(stage, { recursive: true, force: true });
  try {
    await cp(source, stagedWeb, { recursive: true });
    await cp(resolve(desktopRoot, 'frontend'), stagedOverlay, { recursive: true });
    await cp(resolve(desktopRoot, 'scripts'), stagedScripts, { recursive: true });
    const manifest = await createFrontendManifest(desktopRoot, webRoot, { sourceRoot: stagedWeb, overlayRoot: stagedOverlay, scriptsRoot: stagedScripts });
    await assertBuildInputsStable(desktopRoot, manifest);
    // The captured web is bundled as it is: no file of it is replaced. Its index.html serves both
    // hosts and loads /app.js, which for the desktop is web/host.js: it awaits the desktop's
    // platform.boot() (native services hydrated) before the app's modules evaluate. The resolver
    // below swaps platform.js and the storage and service modules for the native bridge.
    await rm(out, { recursive: true, force: true });
    await mkdir(out, { recursive: true });
    // The website's deployment metadata, debug pages and service worker are not app assets.
    const websiteOnly = (path) => /^_.*\.html$/.test(path.split('/').at(-1)) || ['_headers', '_redirects', 'llms.txt', 'robots.txt', 'sitemap.xml', 'sw.js'].map((name) => resolve(stagedWeb, name)).includes(path);
    await cp(stagedWeb, out, { recursive: true, filter: (path) => !websiteOnly(path) });
    await cp(resolve(stagedOverlay, 'service-contract.json'), resolve(out, 'service-contract.json'));
    const workerPaths = ['core/translate/tl-worker.js', 'core/colorize/worker.js'];
    const common = { bundle: true, minify: true, format: 'esm', target: ['es2020'], legalComments: 'none' };
    await build({ ...common, entryPoints: workerPaths.map((p) => resolve(stagedWeb, p)), outdir: out, outbase: stagedWeb });
    const workerId = createHash('sha256').update(await readFile(resolve(out, workerPaths[1]))).digest('hex').slice(0, 12);
    await build({ ...common, target: ['es2022'], entryPoints: [resolve(stagedWeb, 'host.js')], outdir: out, entryNames: 'app', chunkNames: 'chunk-[hash]', splitting: true, metafile: true,
      define: { __NYORA_APP_VERSION__: JSON.stringify(manifest.appVersion), __NYORA_COLORIZER_WORKER_URL__: JSON.stringify(`/core/colorize/worker.js?v=${workerId}`) },
      plugins: [{ name: 'desktop-native-bridge', setup(builder) {
        // Bare names only: a path is matched by where it resolves, so a frontend/ file never matches.
        const names = new Set(Object.keys(nativeBridge).map((path) => path.split('/').at(-1)));
        builder.onResolve({ filter: /\.js$/ }, (args) => {
          if (args.kind === 'entry-point' || !names.has(args.path.split('/').at(-1))) return;
          const target = resolve(dirname(args.importer), args.path);
          for (const [shared, native] of Object.entries(nativeBridge)) if (target === resolve(stagedWeb, shared)) return { path: resolve(stagedOverlay, native) };
        });
        builder.onResolve({ filter: /vendor\/md-elevated-card\.js$/ }, () => ({ path: require.resolve('@material/web/labs/card/elevated-card.js') }));
      } }],
      nodePaths: [resolve(desktopRoot, 'node_modules')],
    });
    const keep = new Set(['app.js', 'env.js', 'oauth.js', 'boot/migrate.js', 'boot/theme.js', 'boot/splash.js', ...workerPaths]);
    const prune = async (dir, rel = '') => {
      for (const entry of await readdir(dir, { withFileTypes: true })) {
        const path = resolve(dir, entry.name);
        const key = rel ? `${rel}/${entry.name}` : entry.name;
        if (entry.isDirectory()) {
          if (key === 'vendor/ort') continue;
          await prune(path, key);
        } else if (entry.name.endsWith('.js') && !keep.has(key) && !entry.name.startsWith('chunk-') && key !== 'vendor/gsap.min.js') await rm(path);
      }
    };
    await prune(out);
    for (const file of await readdir(out)) if (/^(app|chunk-.*)\.js$/.test(file) && /\blocalStorage\s*[.\[]|\bindexedDB\s*[.\[]/.test(await readFile(resolve(out, file), 'utf8'))) throw new Error(`Browser personal storage leaked into desktop bundle: ${file}`);
    await writeFile(resolve(out, 'frontend-manifest.json'), JSON.stringify(manifest, null, 2) + '\n');
    await assertBuildInputsStable(desktopRoot, manifest);
    const previous = resolve(desktopRoot, '.frontend-previous');
    await rm(previous, { recursive: true, force: true });
    const hadPrevious = await rename(finalOut, previous).then(() => true).catch((error) => { if (error.code === 'ENOENT') return false; throw error; });
    try { await rename(out, finalOut); }
    catch (error) { if (hadPrevious) await rename(previous, finalOut); throw error; }
    await rm(previous, { recursive: true, force: true });
    console.log(`Built desktop/dist from ${source}`);
    return finalOut;
  } finally { await rm(stage, { recursive: true, force: true }); }
}

if (process.argv[1] && import.meta.url === pathToFileURL(resolve(process.argv[1])).href) await buildFrontend();
