# Android 云端构建与发布

GitHub Actions（`.github/workflows/android-release.yml`）构建并签名 release APK，先挂到 GitHub Release，再经 SSH 通知服务器上的 `publish-apk.sh` 去 Release 下载（从境外经 SSH 直传 12MB 要 10 分钟以上，不可靠），校验后替换 `latest.apk` 并更新 Redis 版本键。

## GitHub Secrets

| Secret | 内容 |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | release keystore 的 base64 |
| `ANDROID_KEYSTORE_PASSWORD` / `ANDROID_KEY_ALIAS` / `ANDROID_KEY_PASSWORD` | keystore 密码、别名、key 密码 |
| `GOOGLE_SERVICES_JSON_BASE64` | 真实 `app/google-services.json` 的 base64 |
| `CHART_PLAYER_TOKEN` | 对私有仓库 `maimai-chart-player`（子模块）有只读权限的 PAT |
| `DEPLOY_SSH_KEY` | 专用部署私钥（不要用服务器 root 私钥） |
| `DEPLOY_HOST` | `user@host` |
| `DEPLOY_KNOWN_HOSTS` | `ssh-keyscan -t ed25519 <host>` 的输出 |

用 `gh secret set NAME < file` 或 `gh secret set NAME` 交互输入，不要把值写进命令行或日志。

## 服务器一次性配置

1. 生成专用密钥：`ssh-keygen -t ed25519 -N '' -C chafenqi-deploy -f deploy_key`，私钥写入 `DEPLOY_SSH_KEY`，用完删除本地副本。
2. 把 `publish-apk.sh` 放到服务器（例如 `/root/backend/bin/`），`chmod 755`；复制 `publish-apk.env.example` 为同目录的 `publish-apk.env` 并填写：
   - `APK_DIR` 须等于后端 `DATABASE_PATH/static/binaries`（`/api/resource/app/android/latest` 读取这里的 `latest.apk`）；
   - `REDIS_CLI` 为连接后端所用 Redis 的命令，如 `redis-cli -h 127.0.0.1 -p 6379`；
   - `RELEASE_BASE` 为 `https://github.com/<owner>/<repo>/releases/download`；`GH_PROXY` 为优先使用的镜像前缀（如 `https://gh-proxy.com/`，须以 `/` 结尾，可留空），失败后回退直连；`FETCH_MAX_TIME` 为单次 curl 的最长秒数（默认 1800）。URL 只由服务器按 env 拼出，客户端只传 tag 和文件名。
   - `latest.apk` 若是软链接，发布时会被替换为普通文件，原文件保留，备份和回滚都按内容处理。
3. 在目标用户的 `~/.ssh/authorized_keys` 加一行，强制只能执行该脚本：

   ```
   command="/root/backend/bin/publish-apk.sh",restrict ssh-ed25519 AAAA...公钥... chafenqi-deploy
   ```

4. 手动验证（兜底，APK 走 stdin）：`ssh -i deploy_key user@host "check $(sha256sum x.apk | cut -d' ' -f1)" < x.apk`；`publish <build> <name> <sha256>` 同理。

## 发布

```sh
git tag v1.2.12 && git push origin v1.2.12
```

版本名取自 tag（必须是 `v<主>.<次>.<修>`），build 号 = `github.run_number + 1700`（偏移量见 workflow，不得改小；线上起点为 1667）。流程：构建 → 校验证书 SHA-256 → 把 `chafenqi-<名>-<build>-arm64-v8a.apk` 挂到该 tag 的 GitHub Release → SSH 执行 `fetch <tag> <filename> <build> <name> <sha256>`，服务器下载（curl 断点续传、带进度输出，镜像失败回退直连）、校验、替换并写 Redis → 用 `/api/stat/version/app/android` 核对 `androidBuild`。

服务器侧的重试保护：`publish`/`fetch` 拿锁时最多等 40 分钟（`LOCK_WAIT`），因此 CI 重试遇到上一次仍在运行的发布会等它结束；之后若该 APK 已在线则直接返回，不重复下载、不覆盖 `latest.prev.*`。下载失败时 `.part` 文件保留，下次续传；校验和不符则删除。

本地构建仍用原有逻辑（`app/version.properties` 自增）；手动指定版本：`./gradlew assembleRelease -PappVersionName=1.2.12 -PappVersionBuild=1801`（两个属性必须同时给，且不读写 `version.properties`）。

## Dry run

Actions 页面手动运行 `Android Release`（`workflow_dispatch`，输入版本名）：完整构建并校验签名，把 APK 上传到固定 tag `ci-dry-run` 的**预发布**（Release，不存在则自动创建；不能是草稿，草稿资源无法公开下载），再向服务器执行 `fetch-check ci-dry-run <filename> <sha256>`：下载并校验后丢弃，不替换 latest、不改 Redis。日志里有下载耗时。注意：dry-run 会在仓库里留下 `ci-dry-run` 预发布和对应 tag，可随时删除。

## 回滚

在服务器上执行（`SSH_ORIGINAL_COMMAND` 未设置时按参数处理）：

```sh
/root/backend/bin/publish-apk.sh rollback
```

换回 `latest.prev.apk`，并按 `latest.prev.version` 恢复 Redis 两个键；再执行一次会换回去。

## 测试

```sh
bash scripts/server/test-publish-apk.sh     # 脚本 shell 测试（临时目录 + 假 redis-cli + 假 curl）
./gradlew :buildSrc:test testDebugUnitTest  # 版本号解析
```
