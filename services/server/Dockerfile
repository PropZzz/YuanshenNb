FROM golang:1.24-alpine AS builder

RUN apk add --no-cache ca-certificates tzdata
WORKDIR /src

COPY go.mod go.sum ./
RUN go mod download

COPY . .
RUN CGO_ENABLED=0 GOOS=linux go build -trimpath -ldflags="-s -w" -o /out/shixu-api ./cmd/api \
  && CGO_ENABLED=0 GOOS=linux go install github.com/pressly/goose/v3/cmd/goose@v3.30.1 \
  && cp "$(go env GOPATH)/bin/goose" /out/goose

FROM alpine:3.21

RUN apk add --no-cache ca-certificates tzdata wget \
  && addgroup -S shixu \
  && adduser -S -G shixu shixu

WORKDIR /app
COPY --from=builder /out/shixu-api /usr/local/bin/shixu-api
COPY --from=builder /out/goose /usr/local/bin/goose
COPY --from=builder /src/migrations /app/migrations

USER shixu
EXPOSE 8080

HEALTHCHECK --interval=15s --timeout=3s --start-period=10s --retries=3 \
  CMD wget -qO- http://127.0.0.1:8080/api/v1/health | grep -q '"ok":true' || exit 1

ENTRYPOINT ["/usr/local/bin/shixu-api"]
