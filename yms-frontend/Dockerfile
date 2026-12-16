FROM node:24.22.1-bookworm-slim AS build
WORKDIR /web
COPY package*.json .npmrc ./
RUN npm ci
COPY . .
RUN npm run build

FROM caddy:2-alpine
COPY Caddyfile /etc/caddy/Caddyfile
COPY --from=build /web/dist/ /srv/
