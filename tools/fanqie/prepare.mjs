// 从本机桌面插件构建可选的自用包资源，不修改插件仓库。
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';
import { resolve, dirname } from 'node:path';
import { readFile, mkdir, copyFile } from 'node:fs/promises';
import { execFileSync } from 'node:child_process';

const here = dirname(fileURLToPath(import.meta.url));
const plugin = resolve(process.argv[2] || '../oh-mygo-music-fanqie');
const out = resolve(here, '../../app/.fanqie');
const { build } = createRequire(resolve(plugin, 'package.json'))('esbuild');
const ndk = process.env.ANDROID_NDK_HOME;
if (!ndk) throw new Error('请指定 ANDROID_NDK_HOME');
const platform = {win32: 'windows', linux: 'linux', darwin: 'darwin'}[process.platform];
const clang = resolve(ndk, `toolchains/llvm/prebuilt/${platform}-x86_64/bin/clang${platform === 'windows' ? '.exe' : ''}`);
const targets = {
  x86_64: ['amd64', 'x86_64-linux-android'],
  ['arm64' + '-v8a']: ['arm64', 'aarch64-linux-android'],
  'armeabi-v7a': ['arm', 'armv7a-linux-androideabi'],
  x86: ['386', 'i686-linux-android'],
};
for (const [abi, [arch, target]] of Object.entries(targets)) {
  const dir = resolve(out, 'jniLibs', abi);
  await mkdir(dir, {recursive: true});
  execFileSync('go', ['build', '-trimpath', '-buildvcs=false', '-buildmode=pie', '-ldflags=-s -w',
    '-o', resolve(dir, 'libfanqie.so'), './cmd/fanqie-audio'], {
    cwd: resolve(plugin, 'decryptor'), stdio: 'inherit',
    env: {...process.env, GOOS: 'android', GOARCH: arch, CGO_ENABLED: '1', GOARM: '7',
      CC: `"${clang}" --target=${target}23`, GOMAXPROCS: '3'},
  });
  console.log('已构建', abi);
}
const shim = name => resolve(plugin, 'src/shims', name + '.js');
const entry = resolve(plugin, 'src/index.js');
const adapter = await readFile(resolve(here, 'android.js'), 'utf8');
await build({
  stdin: {contents: (await readFile(entry, 'utf8')) + '\n' + adapter, resolveDir: dirname(entry)},
  outfile: resolve(out, 'assets/fanqie.js'), bundle: true, format: 'iife',
  platform: 'neutral', target: 'chrome74', minify: true, legalComments: 'inline',
  inject: [shim('buffer-global')],
  alias: {'node:crypto': shim('crypto'), 'node:zlib': shim('zlib'), 'node:buffer': shim('buffer')},
});
await copyFile(resolve(plugin, 'src/vendor/openfanqie/LICENSE'), resolve(out, 'assets/openfanqie-LICENSE'));
