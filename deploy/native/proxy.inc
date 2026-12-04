proxy_http_version 1.1;
proxy_set_header Host $http_host;
proxy_set_header X-Forwarded-Proto $scheme;
proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
proxy_set_header Upgrade $http_upgrade;
proxy_set_header Connection $yigongbao_connection_upgrade;
proxy_read_timeout 300s;
proxy_send_timeout 300s;
proxy_request_buffering off;
