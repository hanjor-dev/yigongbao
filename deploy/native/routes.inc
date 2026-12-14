client_max_body_size 2g;
location / {
    try_files $uri $uri/ /index.html;
}
location /assets/ {
    try_files $uri =404;
}
location /yi/ {
    include /etc/nginx/snippets/yigongbao-native-proxy.inc;
    proxy_pass http://127.0.0.1:8081/api/;
}
location /api/files/public/ {
    include /etc/nginx/snippets/yigongbao-native-proxy.inc;
    proxy_pass http://127.0.0.1:8081;
}
location /api/imaging/v1/ {
    include /etc/nginx/snippets/yigongbao-native-proxy.inc;
    proxy_pass http://127.0.0.1:8081;
}
