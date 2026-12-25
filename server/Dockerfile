FROM golang:1.27-alpine AS build
WORKDIR /src
COPY go.mod go.sum ./
RUN go mod download
COPY . .
ARG FEEDBACK_REPO
RUN mkdir /out /out/data && \
    CGO_ENABLED=0 go build -trimpath -ldflags "-s -w" -o /out/fresence-server ./server/cmd/fresence-server && \
    CGO_ENABLED=0 go build -trimpath -ldflags "-s -w -X main.repo=${FEEDBACK_REPO}" -o /out/fresence-ops ./server/cmd/fresence-ops

FROM gcr.io/distroless/static-debian12:nonroot AS ops
COPY --from=build --chown=65532:65532 /out/data /data
COPY --from=build /out/fresence-ops /usr/local/bin/fresence-ops
ENTRYPOINT ["/usr/local/bin/fresence-ops"]

FROM gcr.io/distroless/static-debian12:nonroot AS server
COPY --from=build /out/fresence-server /usr/local/bin/fresence-server
ENTRYPOINT ["/usr/local/bin/fresence-server"]
