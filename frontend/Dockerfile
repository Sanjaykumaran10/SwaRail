FROM node:24-alpine AS build
WORKDIR /app
COPY package*.json ./
RUN npm ci --no-audit --no-fund
COPY . .
RUN npm run build

FROM nginx:stable-alpine
COPY nginx.conf /etc/nginx/templates/default.conf.template
COPY 15-swarail-resolver.envsh /docker-entrypoint.d/15-swarail-resolver.envsh
RUN chmod +x /docker-entrypoint.d/15-swarail-resolver.envsh
COPY --from=build /app/dist/swarail/browser /usr/share/nginx/html
EXPOSE 80
