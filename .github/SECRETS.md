# GitHub Actions Secrets 配置清单

## 必需配置

### 签名密钥

#### Debug 签名
1. 生成 Debug 密钥 (如果还没有):
   ```bash
   keytool -genkey -v -keystore debug.keystore -alias debug -keyalg RSA -keysize 2048 -validity 10000 -storepass debug123 -keypass debug123
   ```

2. 转换为 Base64:
   ```bash
   # macOS
   base64 -i debug.keystore | pbcopy
   
   # Linux
   base64 -i debug.keystore -w 0 | xclip -selection clipboard
   
   # Windows PowerShell
   [Convert]::ToBase64String([IO.File]::ReadAllBytes("debug.keystore")) | Set-Clipboard
   ```

3. 在 GitHub 添加 Secrets:
   - `DEBUG_SIGNING_KEY`: Base64 编码的密钥内容
   - `DEBUG_KEY_ALIAS`: `debug`
   - `DEBUG_KEY_PASSWORD`: `debug123`

#### Release 签名
1. 使用本地已有的 `app/release.jks`（已被 `.gitignore` 忽略，不要提交到仓库）。
   CI 会把 `RELEASE_SIGNING_KEY` 解码回 `app/release.jks`，`app/build.gradle.kts` 检测到该文件和下面三个密码环境变量时才启用 release 签名。

2. 转换为 Base64:
   ```bash
   # Windows PowerShell
   [Convert]::ToBase64String([IO.File]::ReadAllBytes("release.jks")) | Set-Clipboard
   ```

3. 在 GitHub 添加 Secrets:
   - `RELEASE_SIGNING_KEY`: Base64 编码的 release.jks
   - `RELEASE_KEY_ALIAS`: 你的密钥别名
   - `RELEASE_KEY_PASSWORD`: 你的密钥密码
   - `RELEASE_STORE_PASSWORD`: 你的密钥库密码

## 可选配置

### 代码覆盖率
- `CODECOV_TOKEN`: 从 https://codecov.io 获取

### Slack 通知
- `SLACK_WEBHOOK_URL`: 从 Slack App 管理页面获取

### 邮件通知
- `EMAIL_USERNAME`: SMTP 邮箱地址
- `EMAIL_PASSWORD`: SMTP 密码或应用专用密码
- `NOTIFICATION_EMAIL`: 接收通知的邮箱地址

### Firebase 部署 (可选)
- `FIREBASE_APP_ID`: Firebase App ID
- `FIREBASE_SERVICE_ACCOUNT`: Firebase 服务账号 JSON 内容

## 配置步骤

1. 打开 GitHub 仓库页面
2. 点击 Settings → Secrets and variables → Actions
3. 点击 "New repository secret"
4. 输入 Secret 名称和值
5. 点击 "Add secret"

## 验证配置

推送代码后，在 Actions 标签页查看流水线运行状态。

## 安全提示

⚠️ **重要**: `release.jks` 是签名私钥，只能保存在本地和 GitHub Secrets 中：

1. 不要把 `release.jks`（或其 Base64）提交到仓库、发到聊天或公开渠道；`.gitignore` 已忽略 `*.jks`。
2. 妥善备份本地 `app/release.jks` 和密码。丢失后新版本将无法覆盖安装旧版本（签名不一致），用户只能卸载重装、数据会丢失。
3. 缺少任一 `RELEASE_*` Secret 时，Release 工作流会直接失败，不会产出未签名包。
