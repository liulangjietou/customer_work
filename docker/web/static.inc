root /usr/share/nginx/html;

location = /healthz {
    access_log off;
    default_type text/plain;
    return 200 "ok\n";
}

# 文件名带内容指纹，可长期缓存；缺失时返回 404，不回退到页面
location /assets/ {
    try_files $uri =404;
    add_header Cache-Control "public, max-age=31536000, immutable";
    add_header X-Content-Type-Options nosniff always;
}

location / {
    try_files $uri $uri/ /index.html;
    add_header Cache-Control "no-cache";
    add_header X-Content-Type-Options nosniff always;
    add_header X-Frame-Options SAMEORIGIN always;
    add_header Referrer-Policy no-referrer always;
}
