# 空白演练机的 PC、H5 和 Nginx（可选）

仅当主机没有可复用的前端站点、且需要浏览器验收时执行。生产站点的后端切换见 [生产发布手册](RELEASE_RUNBOOK.md)，空白主机的后端见 [隔离演练手册](REHEARSAL_RUNBOOK.md)。

## 每次构建前核对请求签名

1. 从目标测试机现有 `runtime.env` 取得已确认的 `APP_SIGN_SECRET`。本机开发配置、示例文件和源码中的默认值均不能替代它。仅在受控构建环境读取，勿输出明文。
2. 分别检查 PC、H5 的 `src/utils/signature.ts`。若签名函数使用源码常量，在各自的临时构建副本中将该常量设为服务器原值，并在这些副本中执行下方构建命令。仅设置 `VITE_APP_SIGN_SECRET` 对写死的常量无效。
3. 上传前核对两端 `dist` 中实际参与请求签名的 JavaScript 都使用同一原值。任一不一致即停止上传，修正构建副本并重新打包。发布后用有权限的账号访问订单统计总览，确认签名接口返回业务成功；没有该账号时将此项登记为待验收。

## 发布 PC 和 H5，配置 Nginx

每个本地 PowerShell 会话先执行 `$target = Read-Host "新测试机 SSH 目标（用户@主机）"`。在 PC 仓库执行：

```powershell
npm ci
if ($LASTEXITCODE -ne 0) { throw 'PC dependency install failed' }
$env:VITE_WS_URL = ''
npm run build
if ($LASTEXITCODE -ne 0) { throw 'PC build failed' }
tar -czf pc-dist.tgz -C dist .
scp pc-dist.tgz "${target}:~/"
```

确认 PC 构建后的 WebSocket 指向当前页面的同源地址，检查本地 `.env.production` 是否包含旧站点地址。若 PowerShell 版本不能保留空环境变量，应在构建机临时移除或清空该构建值。H5 仓库执行：

```powershell
npm ci
if ($LASTEXITCODE -ne 0) { throw 'H5 dependency install failed' }
npm run build
if ($LASTEXITCODE -ne 0) { throw 'H5 build failed' }
tar -czf h5-dist.tgz -C dist .
scp h5-dist.tgz "${target}:~/"
```

两个项目都会输出 `dist`，H5 构建还执行类型检查。两端请求同源 `/yi`，开发代理不会随静态产物发布。首次发布在服务器执行：

```bash
NGINX_USER=www-data
if [[ -f /etc/opencloudos-release ]]; then NGINX_USER=nginx; fi
FRONTEND=/home/app/yigongbao-native/yigongbao-native-frontend
sudo install -d -o root -g root -m 0755 "$FRONTEND" "$FRONTEND/pc" "$FRONTEND/h5"
sudo tar --no-same-owner --no-same-permissions -xzf "$HOME/pc-dist.tgz" -C "$FRONTEND/pc"
sudo tar --no-same-owner --no-same-permissions -xzf "$HOME/h5-dist.tgz" -C "$FRONTEND/h5"
sudo chmod -R a+rX "$FRONTEND/pc" "$FRONTEND/h5"
sudo -u "$NGINX_USER" test -r "$FRONTEND/pc/index.html"
sudo -u "$NGINX_USER" test -r "$FRONTEND/h5/index.html"
```

Nginx 配置参考了 2026-11-18 导出的线上主配置。线上 80/443 入口按 UA 分流 PC/H5，后端 upstream 为 8082，下载和通知 WebSocket 有专门设置，另有监听 8081 的设备入口。本次采用两套回环站点保留 SPA、API 改写和 WebSocket 升级，省去域名和证书依赖。若正式上线要复用原对外入口，再恢复 TLS、同域名分流和需要的设备 WebSocket，并按实测调整下载长超时。

```bash
sudo install -d -m 0755 /etc/nginx/snippets
sudo tee /etc/nginx/snippets/yigongbao-native-routes.conf >/dev/null <<'NGINX'
client_max_body_size 5g;
location / {
    try_files $uri $uri/ /index.html;
}
location /assets/ {
    try_files $uri =404;
}
location /yi/ {
    proxy_pass http://127.0.0.1:8082/api/;
    proxy_http_version 1.1;
    proxy_set_header Host $http_host;
    proxy_set_header X-Forwarded-Proto $scheme;
    proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
    proxy_set_header Upgrade $http_upgrade;
    proxy_set_header Connection $yigongbao_native_connection;
    proxy_read_timeout 300s;
    proxy_send_timeout 300s;
    proxy_request_buffering off;
}
location /api/files/public/ {
    proxy_pass http://127.0.0.1:8082;
}
NGINX

SITE=/etc/nginx/sites-available/yigongbao-native
if [[ -f /etc/opencloudos-release ]]; then SITE=/etc/nginx/conf.d/yigongbao-native.conf; fi
sudo tee "$SITE" >/dev/null <<'NGINX'
map $http_upgrade $yigongbao_native_connection {
    default upgrade;
    '' close;
}

server {
    listen 127.0.0.1:8080;
    server_name localhost;
    root /home/app/yigongbao-native/yigongbao-native-frontend/pc;
    include /etc/nginx/snippets/yigongbao-native-routes.conf;
}

server {
    listen 127.0.0.1:8083;
    server_name localhost;
    root /home/app/yigongbao-native/yigongbao-native-frontend/h5;
    include /etc/nginx/snippets/yigongbao-native-routes.conf;
}
NGINX

if [[ "$SITE" == /etc/nginx/sites-available/* ]]; then
  sudo ln -sfn "$SITE" /etc/nginx/sites-enabled/yigongbao-native
fi
sudo nginx -t
```

`proxy_pass` 的末尾斜杠负责把 `/yi/` 换为 `/api/`。通知路径走同一代理并传递 Upgrade；本地文件路径保持 URI 转发。若对外发布，按实际域名更新 `NATIVE_FILE_BASE_URL`。上传的实际可用大小同时受 Nginx、Spring multipart 请求总大小和业务文件大小限制，multipart 开销会计入请求总大小。

