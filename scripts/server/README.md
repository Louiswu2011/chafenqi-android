# Android 云端构建与发布

GitHub Actions（`.github/workflows/android-release.yml`）构建并签名 release APK，经 SSH 推到服务器，由服务器上的 `publish-apk.sh` 替换 `latest.apk` 并更新 Redis 版本键，最后在 GitHub Release 存档。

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
   - `REDIS_CLI` 为连接后端所用 Redis 的命令，如 `redis-cli -u redis://...`。
3. 在目标用户的 `~/.ssh/authorized_keys` 加一行，强制只能执行该脚本：

   ```
   command="/root/backend/bin/publish-apk.sh",restrict ssh-ed25519 AAAA...公钥... chafenqi-deploy
   ```

4. 在 runner 之外手动验证：`ssh -i deploy_key user@host "check $(sha256sum x.apk | cut -d' ' -f1)" < x.apk`。

## 发布

```sh
git tag v1.2.12 && git push origin v1.2.12
```

版本名取自 tag（必须是 `v<主>.<次>.<修>`），build 号 = `github.run_number + 1700`（偏移量见 workflow，不得改小；线上起点为 1667）。流程：构建 → 校验证书 SHA-256 → 上传（失败重试 3 次）→ 用 `/api/stat/version/app/android` 核对 `androidBuild` → 建 GitHub Release。

本地构建仍用原有逻辑（`app/version.properties` 自增）；手动指定版本：`./gradlew assembleRelease -PappVersionName=1.2.12 -PappVersionBuild=1801`（两个属性必须同时给，且不读写 `version.properties`）。

## Dry run

Actions 页面手动运行 `Android Release`（`workflow_dispatch`，输入版本名）：完整构建并校验签名，向服务器执行 `check <sha256>`，上传后校验并丢弃，不替换 latest、不改 Redis、不建 Release。日志里有上传耗时。

## 回滚

在服务器上执行（`SSH_ORIGINAL_COMMAND` 未设置时按参数处理）：

```sh
/root/backend/bin/publish-apk.sh rollback
```

换回 `latest.prev.apk`，并按 `latest.prev.version` 恢复 Redis 两个键；再执行一次会换回去。

## 测试

```sh
bash scripts/server/test-publish-apk.sh     # 脚本 shell 测试（临时目录 + 假 redis-cli）
./gradlew :buildSrc:test testDebugUnitTest  # 版本号解析
```
