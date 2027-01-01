FROM nginx:alpine
COPY browser/ /usr/share/nginx/html/
COPY default.conf.template /etc/nginx/templates/default.conf.template
