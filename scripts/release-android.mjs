#!/usr/bin/env node
/**
 * 栖忆 Android 应用内更新一键发版脚本（零依赖 Node.js ESM）
 *
 * 功能：
 * 1. 强校验正式 Release Keystore 已配置（防止误发 debug 签名包破坏覆盖升级）
 * 2. 自动调用 Gradle 编译 standard / companionVault Release APK
 * 3. 流式计算 SHA-256 与精确字节数，生成符合 AppUpdateManager 协议的 latest.json
 * 4. 可选原子上线方式：
 *    - GitHub 私有库 Releases（配合 Cloudflare Worker）：--github-repo 4586j/qiyi-releases
 *      （强校验私园渠道必须为 Private 仓库 → 先传 APK → HTTPS HEAD 验活 → 最后原子覆盖 latest.json）
 *    - 自有服务器 SSH/SCP：--ssh-target user@host --remote-dir /var/www/qiyi-updates/qiyi
 *
 * 常用示例：
 *   node scripts/release-android.mjs --help
 *   node scripts/release-android.mjs --channel all --github-repo 4586j/qiyi-releases --notes "1. 优化体验"
 *   node scripts/release-android.mjs --channel standard --ssh-target root@1.2.3.4 --remote-dir /var/www/qiyi-updates/qiyi
 */

import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const REPO_ROOT = path.resolve(__dirname, '..');
const ANDROID_DIR = path.join(REPO_ROOT, 'android');
const GRADLE_FILE = path.join(ANDROID_DIR, 'app', 'build.gradle.kts');
const LOCAL_PROPS_FILE = path.join(ANDROID_DIR, 'local.properties');

const CHANNEL_SPECS = {
  standard: {
    channel: 'standard',
    gradleTask: 'assembleStandardRelease',
    apkRelativePath: path.join('app', 'build', 'outputs', 'apk', 'standard', 'release', 'app-standard-release.apk'),
    defaultSubpath: 'standard',
    defaultGithubTag: 'updates-standard',
    versionSuffix: '',
  },
  companionVault: {
    channel: 'companionVault',
    gradleTask: 'assembleCompanionVaultRelease',
    apkRelativePath: path.join('app', 'build', 'outputs', 'apk', 'companionVault', 'release', 'app-companionVault-release.apk'),
    defaultSubpath: 'vault',
    defaultGithubTag: 'updates-vault',
    versionSuffix: '-vault',
  },
};

function printHelp() {
  console.log(`
栖忆 Android 应用内更新发版工具

用法：
  node scripts/release-android.mjs [选项]

主要选项：
  --channel <standard|companionVault|all>   发版渠道（默认 standard）
  --base-url <https://...>                  更新根地址（默认读取 QIYI_UPDATE_BASE_URL）
  --backup-base-url <https://...>           备用镜像根地址（可选）
  --vault-subpath <path>                    私园版 URL 子目录（默认 vault，可设为难以猜测的私有路径）
  --notes <text>                            更新日志正文（支持 \\n 换行）
  --notes-file <path>                       从文件读取更新日志正文
  --min-version-code <N>                    最低兼容版本号（低于此版本触发强更，默认 0）
  --force                                   强制所有旧版本更新
  --rollout <0-100>                         灰度放量百分比（默认 100）
  --out <dir>                               本地成品输出目录（默认 android/release-out）
  --skip-build                              跳过 Gradle 编译，直接使用现有 Release APK
  --allow-debug-signing                     仅本地联调用：允许未配置正式 Keystore 时继续

可选原子推送到 GitHub 私有库 Releases（配合 Cloudflare Worker，推荐）：
  --github-repo <owner/repo>                目标 GitHub 私有仓库（默认读 QIYI_UPDATE_GITHUB_REPO）
  --github-tag-standard <tag>               标准版滚动 Release Tag（默认 updates-standard）
  --github-tag-vault <tag>                  私园版滚动 Release Tag（默认 updates-vault）
  --skip-verify                             推送 APK 后跳过 HTTPS HEAD 验活（不推荐）

可选原子推送到自有服务器（需本机可用 ssh / scp）：
  --ssh-target <user@host>                  服务器 SSH 地址（支持 ~/.ssh/config 别名）
  --ssh-port <port>                         SSH 端口（默认 22）
  --remote-dir <path>                       服务器静态根目录（例如 /var/www/qiyi-updates/qiyi）

其他：
  --print-caddy                             打印国内服务器 Caddy v2 + Cloudflare DNS Only 配置模板
  --print-nginx                             打印国内服务器 Nginx + Cloudflare DNS Only 配置模板
  --help                                    显示本帮助
`.trim());
}

function printCaddyTemplate() {
  console.log(`
# ==============================================================================
# 栖忆 Android 应用内更新 · 国内服务器 Caddy v2 配置模板（推荐，自动 HTTPS）
# 配合 Cloudflare DNS 解析使用时：
#   1. 在 Cloudflare DNS 添加 A 记录指向国内服务器 IP
#   2. Proxy status 必须设为 "DNS only"（灰色云朵），避免国内手机绕海外降速
#   3. Caddy 自动签发与续签 Let's Encrypt HTTPS 证书，无需 certbot
# ==============================================================================

qiyi-dl.yourdomain.com {
	header {
		X-Robots-Tag "noindex, nofollow, noarchive"
		X-Content-Type-Options "nosniff"
		X-Frame-Options "DENY"
		Referrer-Policy "no-referrer"
		Strict-Transport-Security "max-age=31536000; includeSubDomains"
		-Server
	}

	root * /var/www/qiyi-updates

	@stdManifest path /qiyi/standard/latest.json
	handle @stdManifest {
		header Cache-Control "no-store, no-cache, must-revalidate"
		file_server
	}

	@stdApk path /qiyi/standard/*.apk
	handle @stdApk {
		header Cache-Control "public, max-age=31536000, immutable"
		header Content-Type "application/vnd.android.package-archive"
		file_server
	}

	@vaultAuth {
		path /qiyi/vault/*
		header X-QiYi-Update-Token REPLACE_WITH_LONG_RANDOM_TOKEN
	}
	handle @vaultAuth {
		@vaultManifest path /qiyi/vault/latest.json
		header @vaultManifest Cache-Control "no-store, no-cache, must-revalidate"
		@vaultApk path /qiyi/vault/*.apk
		header @vaultApk Cache-Control "private, max-age=31536000, immutable"
		header @vaultApk Content-Type "application/vnd.android.package-archive"
		file_server
	}

	@vaultBlocked path /qiyi/vault/*
	handle @vaultBlocked {
		respond 403
	}

	handle {
		respond 404
	}
}
`.trim());
}

function printNginxTemplate() {
  console.log(`
# ==============================================================================
# 栖忆 Android 应用内更新 · 国内服务器 Nginx 配置模板
# 配合 Cloudflare DNS 解析使用时：
#   1. 在 Cloudflare DNS 添加 A/AAAA 记录指向国内服务器 IP
#   2. Proxy status 必须设为 "DNS only"（灰色云朵），让国内手机直连源站避免绕海外降速
#   3. 服务器用 certbot / acme.sh（Cloudflare DNS-01 插件）自动签发 Let's Encrypt HTTPS 证书
# ==============================================================================

server {
    listen 443 ssl http2;
    server_name dl.yourdomain.com;

    ssl_certificate     /etc/letsencrypt/live/dl.yourdomain.com/fullchain.pem;
    ssl_certificate_key /etc/letsencrypt/live/dl.yourdomain.com/privkey.pem;
    ssl_protocols       TLSv1.2 TLSv1.3;

    root /var/www/qiyi-updates;
    autoindex off;

    # 1) standard 公开渠道
    location = /qiyi/standard/latest.json {
        add_header Cache-Control "no-store, no-cache, must-revalidate" always;
        add_header X-Content-Type-Options "nosniff" always;
    }

    location ~ ^/qiyi/standard/.*\\.apk$ {
        add_header Cache-Control "public, max-age=31536000, immutable" always;
        add_header X-Content-Type-Options "nosniff" always;
        default_type application/vnd.android.package-archive;
    }

    # 2) companionVault 私园渠道（强口令鉴权，防止密室 APK 被公网爬取）
    location ^~ /qiyi/vault/ {
        if ($http_x_qiyi_update_token != "REPLACE_WITH_LONG_RANDOM_TOKEN") {
            return 403;
        }
        location = /qiyi/vault/latest.json {
            if ($http_x_qiyi_update_token != "REPLACE_WITH_LONG_RANDOM_TOKEN") {
                return 403;
            }
            add_header Cache-Control "no-store, no-cache, must-revalidate" always;
            add_header X-Content-Type-Options "nosniff" always;
        }
        location ~ \\.apk$ {
            if ($http_x_qiyi_update_token != "REPLACE_WITH_LONG_RANDOM_TOKEN") {
                return 403;
            }
            add_header Cache-Control "private, max-age=31536000, immutable" always;
            add_header X-Content-Type-Options "nosniff" always;
            default_type application/vnd.android.package-archive;
        }
    }

    # 兜底拒绝其他路径
    location / {
        return 404;
    }
}
`.trim());
}

function parseArgs(argv) {
  const opts = {
    channel: 'standard',
    baseUrl: '',
    backupBaseUrl: '',
    vaultSubpath: 'vault',
    notes: '',
    notesFile: '',
    minVersionCode: 0,
    force: false,
    rollout: 100,
    outDir: path.join(ANDROID_DIR, 'release-out'),
    skipBuild: false,
    allowDebugSigning: false,
    githubRepo: '',
    githubTagStandard: 'updates-standard',
    githubTagVault: 'updates-vault',
    sshTarget: '',
    sshPort: '22',
    remoteDir: '',
    skipVerify: false,
    printCaddy: false,
    printNginx: false,
    help: false,
  };

  for (let i = 0; i < argv.length; i += 1) {
    const arg = argv[i];
    const next = () => {
      if (i + 1 >= argv.length) throw new Error(`参数 ${arg} 缺少取值`);
      i += 1;
      return argv[i];
    };
    switch (arg) {
      case '--help':
      case '-h':
        opts.help = true;
        break;
      case '--print-caddy':
        opts.printCaddy = true;
        break;
      case '--print-nginx':
        opts.printNginx = true;
        break;
      case '--channel':
        opts.channel = next();
        break;
      case '--base-url':
        opts.baseUrl = next();
        break;
      case '--backup-base-url':
        opts.backupBaseUrl = next();
        break;
      case '--vault-subpath':
        opts.vaultSubpath = next();
        break;
      case '--notes':
        opts.notes = next().replace(/\\n/g, '\n');
        break;
      case '--notes-file':
        opts.notesFile = next();
        break;
      case '--min-version-code':
        opts.minVersionCode = Number.parseInt(next(), 10);
        break;
      case '--force':
        opts.force = true;
        break;
      case '--rollout':
        opts.rollout = Number.parseInt(next(), 10);
        break;
      case '--out':
        opts.outDir = path.resolve(next());
        break;
      case '--skip-build':
        opts.skipBuild = true;
        break;
      case '--allow-debug-signing':
        opts.allowDebugSigning = true;
        break;
      case '--github-repo':
        opts.githubRepo = next();
        break;
      case '--github-tag-standard':
        opts.githubTagStandard = next();
        break;
      case '--github-tag-vault':
        opts.githubTagVault = next();
        break;
      case '--ssh-target':
        opts.sshTarget = next();
        break;
      case '--ssh-port':
        opts.sshPort = next();
        break;
      case '--remote-dir':
        opts.remoteDir = next();
        break;
      case '--skip-verify':
        opts.skipVerify = true;
        break;
      default:
        throw new Error(`未知参数：${arg}（使用 --help 查看用法）`);
    }
  }
  return opts;
}

function readPropertiesFile(filePath) {
  const props = new Map();
  if (!fs.existsSync(filePath)) return props;
  const lines = fs.readFileSync(filePath, 'utf8').split(/\r?\n/);
  for (const rawLine of lines) {
    const line = rawLine.trim();
    if (!line || line.startsWith('#') || line.startsWith('!')) continue;
    const eq = line.indexOf('=');
    if (eq <= 0) continue;
    const key = line.slice(0, eq).trim();
    const val = line.slice(eq + 1).trim().replace(/\\\\/g, '\\');
    props.set(key, val);
  }
  return props;
}

function getProp(localProps, key, fallback = '') {
  const fromEnv = process.env[key];
  if (fromEnv && fromEnv.trim()) return fromEnv.trim();
  const fromLocal = localProps.get(key);
  if (fromLocal && fromLocal.trim()) return fromLocal.trim();
  return fallback;
}

function parseGradleVersion(gradlePath) {
  const src = fs.readFileSync(gradlePath, 'utf8');
  const codeMatch = src.match(/versionCode\s*=\s*(\d+)/);
  const nameMatch = src.match(/versionName\s*=\s*"([^"]+)"/);
  if (!codeMatch || !nameMatch) {
    throw new Error(`无法从 ${gradlePath} 解析 versionCode / versionName`);
  }
  return {
    versionCode: Number.parseInt(codeMatch[1], 10),
    versionName: nameMatch[1].trim(),
  };
}

function sha256File(filePath) {
  const hash = crypto.createHash('sha256');
  const fd = fs.openSync(filePath, 'r');
  try {
    const buf = Buffer.allocUnsafe(64 * 1024);
    while (true) {
      const n = fs.readSync(fd, buf, 0, buf.length, null);
      if (n <= 0) break;
      hash.update(buf.subarray(0, n));
    }
  } finally {
    fs.closeSync(fd);
  }
  return hash.digest('hex');
}

function spawnCrossPlatform(command, args, options = {}) {
  const isWinBatch = process.platform === 'win32' && /\.(bat|cmd)$/i.test(command);
  if (isWinBatch) {
    // Node.js 22+ rejects spawning .bat/.cmd directly with shell:false (EINVAL)
    const comspec = process.env.ComSpec || 'cmd.exe';
    return spawnSync(comspec, ['/d', '/s', '/c', command, ...args], {
      shell: false,
      windowsHide: true,
      ...options,
    });
  }
  return spawnSync(command, args, {
    shell: false,
    ...options,
  });
}

function runChecked(command, args, options = {}) {
  const res = spawnCrossPlatform(command, args, {
    stdio: 'inherit',
    ...options,
  });
  if (res.error) throw res.error;
  if (res.status !== 0) {
    throw new Error(`命令执行失败（退出码 ${res.status}）：${command} ${args.join(' ')}`);
  }
}

function assertSafeRemoteToken(value, label) {
  if (!/^[a-zA-Z0-9._/@:-]+$/.test(value)) {
    throw new Error(`${label} 包含非法字符：${value}`);
  }
}

function runCapture(command, args, options = {}) {
  const res = spawnCrossPlatform(command, args, {
    encoding: 'utf8',
    ...options,
  });
  if (res.error) throw res.error;
  return res;
}

function resolveGhExecutable() {
  const envBin = process.env.QIYI_GH_BIN;
  if (envBin && fs.existsSync(envBin)) return envBin;
  if (process.platform === 'win32') {
    const whereRes = spawnSync('where.exe', ['gh'], { encoding: 'utf8', shell: false });
    if (whereRes.status === 0 && whereRes.stdout) {
      const candidates = whereRes.stdout.split(/\r?\n/).map((s) => s.trim()).filter(Boolean);
      const exe = candidates.find((p) => /\.exe$/i.test(p));
      if (exe) return exe;
      if (candidates[0]) return candidates[0];
    }
    return 'gh.cmd';
  }
  return 'gh';
}

async function publishChannelToGithubRelease({
  githubRepo,
  tag,
  channel,
  localApkPath,
  localManifestPath,
  apkUrl,
  expectedBytes,
  verifyToken,
  skipVerify,
}) {
  assertSafeRemoteToken(githubRepo, 'githubRepo');
  assertSafeRemoteToken(tag, 'githubTag');
  const gh = resolveGhExecutable();

  // Security guardrail: NEVER upload companionVault APK into a public GitHub repository
  const repoInfoRes = runCapture(gh, ['repo', 'view', githubRepo, '--json', 'isPrivate,nameWithOwner']);
  if (repoInfoRes.status !== 0) {
    throw new Error(`无法访问 GitHub 仓库 ${githubRepo}（请确认已登录 gh 且仓库已创建）：${(repoInfoRes.stderr || repoInfoRes.stdout || '').trim()}`);
  }
  const repoInfo = JSON.parse(repoInfoRes.stdout);
  if (channel === 'companionVault' && !repoInfo.isPrivate) {
    throw new Error(`安全拦截：拒绝将 companionVault 私园安装包上传到公开仓库 ${githubRepo}！请使用私有仓库（Private）。`);
  }

  // Ensure rolling release tag exists
  const viewRes = runCapture(gh, ['release', 'view', tag, '-R', githubRepo, '--json', 'tagName']);
  if (viewRes.status !== 0) {
    console.log(`\n[GitHub Publish] 创建滚动发布通道 ${githubRepo}@${tag} ...`);
    const createRes = runCapture(gh, [
      'release', 'create', tag,
      '-R', githubRepo,
      '--title', `QiYi Android Updates (${channel})`,
      '--notes', `Rolling in-app update channel for ${channel}. Managed automatically by scripts/release-android.mjs.`,
    ]);
    if (createRes.status !== 0) {
      throw new Error(`创建 GitHub Release ${tag} 失败：${(createRes.stderr || createRes.stdout || '').trim()}`);
    }
  }

  console.log(`[GitHub Publish] 上传 APK 至 ${githubRepo}@${tag} ...`);
  runChecked(gh, ['release', 'upload', tag, localApkPath, '-R', githubRepo, '--clobber']);

  if (!skipVerify) {
    console.log(`[GitHub Publish] HTTPS HEAD 验活 ${apkUrl} ...`);
    await verifyRemoteApkHead(apkUrl, expectedBytes, verifyToken);
    console.log('[GitHub Publish] Worker + GitHub 链路验活通过。');
  }

  console.log(`[GitHub Publish] 原子更新 latest.json 至 ${githubRepo}@${tag} ...`);
  runChecked(gh, ['release', 'upload', tag, localManifestPath, '-R', githubRepo, '--clobber']);
  console.log(`[GitHub Publish] 完成：${channel} 已通过 ${githubRepo}@${tag} 原子上线！`);
}

async function verifyRemoteApkHead(url, expectedBytes, token) {
  const headers = {};
  if (token) headers['X-QiYi-Update-Token'] = token;
  const resp = await fetch(url, { method: 'HEAD', headers });
  if (!resp.ok) {
    throw new Error(`远端 APK 验活失败：${url} 返回 HTTP ${resp.status}`);
  }
  const lenHeader = resp.headers.get('content-length');
  if (lenHeader && Number.parseInt(lenHeader, 10) !== expectedBytes) {
    throw new Error(`远端 APK 字节数不匹配：期望 ${expectedBytes}，远端返回 ${lenHeader}`);
  }
}

async function publishChannelOverSsh({
  sshTarget,
  sshPort,
  remoteDir,
  subpath,
  localApkPath,
  localManifestPath,
  apkFileName,
  apkUrl,
  expectedBytes,
  verifyToken,
  skipVerify,
}) {
  assertSafeRemoteToken(sshTarget, 'sshTarget');
  assertSafeRemoteToken(sshPort, 'sshPort');
  assertSafeRemoteToken(remoteDir, 'remoteDir');
  assertSafeRemoteToken(subpath, 'subpath');
  assertSafeRemoteToken(apkFileName, 'apkFileName');

  const cleanRemoteRoot = remoteDir.replace(/\/+$/, '');
  const remoteChannelDir = `${cleanRemoteRoot}/${subpath}`;
  const remoteApkTmp = `${remoteChannelDir}/${apkFileName}.tmp`;
  const remoteApkFinal = `${remoteChannelDir}/${apkFileName}`;
  const remoteManifestTmp = `${remoteChannelDir}/latest.json.tmp`;
  const remoteManifestFinal = `${remoteChannelDir}/latest.json`;

  console.log(`\n[Publish] 创建远端目录 ${remoteChannelDir} ...`);
  runChecked('ssh', ['-p', sshPort, sshTarget, `mkdir -p '${remoteChannelDir}'`]);

  console.log(`[Publish] 上传 APK 至 ${remoteApkFinal} ...`);
  runChecked('scp', ['-P', sshPort, localApkPath, `${sshTarget}:${remoteApkTmp}`]);
  runChecked('ssh', ['-p', sshPort, sshTarget, `mv -f '${remoteApkTmp}' '${remoteApkFinal}'`]);

  if (!skipVerify) {
    console.log(`[Publish] HEAD 验活 ${apkUrl} ...`);
    await verifyRemoteApkHead(apkUrl, expectedBytes, verifyToken);
    console.log('[Publish] APK 验活通过。');
  }

  console.log(`[Publish] 原子更新清单 ${remoteManifestFinal} ...`);
  runChecked('scp', ['-P', sshPort, localManifestPath, `${sshTarget}:${remoteManifestTmp}`]);
  runChecked('ssh', ['-p', sshPort, sshTarget, `mv -f '${remoteManifestTmp}' '${remoteManifestFinal}'`]);
  console.log(`[Publish] 完成：${subpath}/latest.json 已上线！`);
}

async function main() {
  const opts = parseArgs(process.argv.slice(2));
  if (opts.help) {
    printHelp();
    return;
  }
  if (opts.printCaddy) {
    printCaddyTemplate();
    return;
  }
  if (opts.printNginx) {
    printNginxTemplate();
    return;
  }

  if (!Number.isInteger(opts.rollout) || opts.rollout < 0 || opts.rollout > 100) {
    throw new Error('--rollout 必须为 0~100 之间的整数');
  }
  if (!Number.isInteger(opts.minVersionCode) || opts.minVersionCode < 0) {
    throw new Error('--min-version-code 必须为非负整数');
  }

  const localProps = readPropertiesFile(LOCAL_PROPS_FILE);
  const baseUrl = (opts.baseUrl || getProp(localProps, 'QIYI_UPDATE_BASE_URL')).replace(/\/+$/, '');
  if (!baseUrl) {
    throw new Error('缺少更新根地址：请通过 --base-url 或 android/local.properties 中的 QIYI_UPDATE_BASE_URL 指定（如 https://dl.yourdomain.com/qiyi）');
  }
  if (!baseUrl.startsWith('https://')) {
    throw new Error(`出于安全要求，--base-url 必须以 https:// 开头，当前值：${baseUrl}`);
  }

  const backupBaseUrl = opts.backupBaseUrl.replace(/\/+$/, '');
  if (backupBaseUrl && !backupBaseUrl.startsWith('https://')) {
    throw new Error(`--backup-base-url 必须以 https:// 开头，当前值：${backupBaseUrl}`);
  }

  let releaseNotes = opts.notes;
  if (opts.notesFile) {
    releaseNotes = fs.readFileSync(path.resolve(opts.notesFile), 'utf8').trim();
  }
  if (!releaseNotes) {
    releaseNotes = '1. 优化交互体验与稳定性\n2. 修复已知问题';
  }

  const targets = opts.channel === 'all'
    ? [CHANNEL_SPECS.standard, CHANNEL_SPECS.companionVault]
    : CHANNEL_SPECS[opts.channel]
      ? [CHANNEL_SPECS[opts.channel]]
      : null;
  if (!targets) {
    throw new Error(`无效渠道 "${opts.channel}"，仅支持 standard / companionVault / all`);
  }

  const { versionCode, versionName } = parseGradleVersion(GRADLE_FILE);
  console.log(`[Release] 读取到当前 Android 版本：v${versionName} (versionCode=${versionCode})`);

  if (!opts.skipBuild) {
    const gradleBin = process.platform === 'win32'
      ? path.join(ANDROID_DIR, 'gradlew.bat')
      : path.join(ANDROID_DIR, 'gradlew');
    const tasks = targets.map((t) => t.gradleTask);
    const buildEnv = { ...process.env };
    if (!opts.allowDebugSigning) {
      buildEnv.QIYI_REQUIRE_RELEASE_SIGNING = 'true';
    }
    console.log(`[Release] 执行 Gradle 构建：${tasks.join(' ')}`);
    runChecked(gradleBin, tasks, { cwd: ANDROID_DIR, env: buildEnv });
  }

  const vaultToken = getProp(localProps, 'QIYI_UPDATE_VAULT_TOKEN');
  const githubRepo = (opts.githubRepo || getProp(localProps, 'QIYI_UPDATE_GITHUB_REPO')).trim();
  const publishedAt = new Date().toISOString();

  for (const spec of targets) {
    const builtApk = path.join(ANDROID_DIR, spec.apkRelativePath);
    if (!fs.existsSync(builtApk)) {
      throw new Error(`未找到编译产物 APK：${builtApk}`);
    }

    const subpath = (spec.channel === 'companionVault' ? opts.vaultSubpath : spec.defaultSubpath)
      .replace(/^\/+|\/+$/g, '');
    const fullVersionName = `${versionName}${spec.versionSuffix}`;
    const safeFileVersion = fullVersionName.replace(/[^a-zA-Z0-9._-]/g, '-');
    const apkFileName = `qiyi-${spec.channel.toLowerCase()}-${safeFileVersion}-vc${versionCode}.apk`;

    const channelOutDir = path.join(opts.outDir, subpath);
    fs.mkdirSync(channelOutDir, { recursive: true });
    const outApkPath = path.join(channelOutDir, apkFileName);
    fs.copyFileSync(builtApk, outApkPath);

    const sizeBytes = fs.statSync(outApkPath).size;
    const sha256 = sha256File(outApkPath);
    const apkUrl = `${baseUrl}/${subpath}/${apkFileName}`;
    const backupUrls = backupBaseUrl ? [`${backupBaseUrl}/${subpath}/${apkFileName}`] : [];

    const manifest = {
      schemaVersion: 1,
      channel: spec.channel,
      latestVersionCode: versionCode,
      latestVersionName: fullVersionName,
      minSupportedVersionCode: opts.minVersionCode,
      forceUpdate: opts.force,
      publishedAt,
      releaseNotes,
      apkUrl,
      backupUrls,
      sha256,
      sizeBytes,
      rolloutPercent: opts.rollout,
    };

    const outManifestPath = path.join(channelOutDir, 'latest.json');
    fs.writeFileSync(outManifestPath, `${JSON.stringify(manifest, null, 2)}\n`, 'utf8');

    console.log(`\n[Release] 已生成 ${spec.channel} 发版产物：`);
    console.log(`  APK     : ${outApkPath}`);
    console.log(`  Manifest: ${outManifestPath}`);
    console.log(`  Size    : ${sizeBytes} bytes (${(sizeBytes / (1024 * 1024)).toFixed(2)} MB)`);
    console.log(`  SHA-256 : ${sha256}`);
    console.log(`  APK URL : ${apkUrl}`);

    if (githubRepo) {
      const tag = spec.channel === 'companionVault' ? opts.githubTagVault : opts.githubTagStandard;
      await publishChannelToGithubRelease({
        githubRepo,
        tag,
        channel: spec.channel,
        localApkPath: outApkPath,
        localManifestPath: outManifestPath,
        apkUrl,
        expectedBytes: sizeBytes,
        verifyToken: spec.channel === 'companionVault' ? vaultToken : '',
        skipVerify: opts.skipVerify,
      });
    } else if (opts.sshTarget) {
      if (!opts.remoteDir) {
        throw new Error('使用 --ssh-target 自动推送时必须同时指定 --remote-dir');
      }
      await publishChannelOverSsh({
        sshTarget: opts.sshTarget,
        sshPort: opts.sshPort,
        remoteDir: opts.remoteDir,
        subpath,
        localApkPath: outApkPath,
        localManifestPath: outManifestPath,
        apkFileName,
        apkUrl,
        expectedBytes: sizeBytes,
        verifyToken: spec.channel === 'companionVault' ? vaultToken : '',
        skipVerify: opts.skipVerify,
      });
    }
  }
}

main().catch((err) => {
  console.error(`\n[Release Error] ${err.message}`);
  process.exitCode = 1;
});
