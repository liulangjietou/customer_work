proxy_http_version 1.1;
proxy_set_header Host $host;
proxy_set_header X-Real-IP $remote_addr;
proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
proxy_set_header Upgrade $http_upgrade;
proxy_set_header Connection $connection_upgrade;
# 对话与 AI 编码是流式响应，缓冲会让用户等到整段生成完才看到内容
proxy_buffering off;
proxy_read_timeout 600s;
proxy_send_timeout 600s;
