FROM golang:1.25-bookworm AS go

FROM agents-base

USER root

ENV GOPATH=/home/agent/go

ENV PATH="${PATH}:/usr/local/go/bin:${GOPATH}/bin"

COPY --from=go /usr/local/go /usr/local/go

RUN mkdir -p "${GOPATH}" \
    && chown -R agent:agent "${GOPATH}"

RUN apt-get update && apt-get install -y gh

USER agent

WORKDIR /workspace

CMD ["opencode"]