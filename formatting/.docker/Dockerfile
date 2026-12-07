FROM node:26.13.1-alpine@sha256:6bd9ab43c0ec0190ca7b2d193906cb8b7edf6e7f4afa43ddeccd6452710bffb5 AS build

ARG COREPACK_VERSION

WORKDIR /build

RUN npm install --global "corepack@${COREPACK_VERSION:?build argument required}" \
  && corepack enable

COPY package.json yarn.lock .yarnrc.yml ./

RUN yarn workspaces focus --production

FROM node:26.13.1-alpine@sha256:6bd9ab43c0ec0190ca7b2d193906cb8b7edf6e7f4afa43ddeccd6452710bffb5

ENV BUILD_DIR=lib
ENV NODE_ENV=production

WORKDIR /opt/particify/formatting-service

COPY package.json ./
COPY --from=build /build/node_modules node_modules/
COPY $BUILD_DIR lib

EXPOSE 3020

USER 65532:65532

CMD ["node", "lib/index.js"]
