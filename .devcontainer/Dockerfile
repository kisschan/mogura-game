# Docker Official Image: Node.js 24 LTS, checked 2026-12-22.
FROM node:24.24.0-bookworm@sha256:94e2ee3f505eff24c7ce2b866a6df9285f9652c42c9beefd1070ec3effc13e1f

ARG TZ=Asia/Tokyo
ENV TZ="$TZ"

ARG CLAUDE_CODE_VERSION=2.1.319
ARG CODEX_CLI_VERSION=0.167.0
# GitHub CLI 公式リリース（Debianの2.23.0は既知の脆弱性があるため使わない。2026-12-22確認）
ARG GH_VERSION=2.108.0
ARG GH_SHA256_AMD64=76a64c047e63e296c7dc193ec56918dd852b6da8f1dbeeab5e60eb1faed01b7f
ARG GH_SHA256_ARM64=dc79baf37de1cd59e48ea51176ab2e2f86822da14fc1f7aec7a9c5f6792843ac

# 基本ツール + ファイアウォール用パッケージ
RUN apt-get update && apt-get install -y --no-install-recommends \
    less git procps sudo fzf zsh man-db unzip gnupg2 \
    iptables ipset iproute2 dnsutils aggregate jq \
    bubblewrap socat \
    openjdk-17-jdk \
    && apt-get clean && rm -rf /var/lib/apt/lists/*

ENV JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64

COPY certs/ /usr/local/share/ca-certificates/devcontainer/
RUN if find /usr/local/share/ca-certificates/devcontainer -type f -name '*.crt' | grep -q .; then \
        update-ca-certificates; \
    fi
ENV NODE_EXTRA_CA_CERTS=/etc/ssl/certs/ca-certificates.crt

# 追加証明書の登録後に取得し、固定したSHA-256と一致したものだけを入れる
RUN arch="$(dpkg --print-architecture)" \
    && case "$arch" in \
        amd64) gh_sha256="$GH_SHA256_AMD64" ;; \
        arm64) gh_sha256="$GH_SHA256_ARM64" ;; \
        *) echo "unsupported architecture: $arch" >&2; exit 1 ;; \
    esac \
    && curl -fsSL -o /tmp/gh.deb "https://github.com/cli/cli/releases/download/v${GH_VERSION}/gh_${GH_VERSION}_linux_${arch}.deb" \
    && echo "${gh_sha256}  /tmp/gh.deb" | sha256sum -c - \
    && apt-get update && apt-get install -y --no-install-recommends /tmp/gh.deb \
    && rm /tmp/gh.deb && apt-get clean && rm -rf /var/lib/apt/lists/*

ARG USERNAME=node

# bash履歴の永続化
RUN SNIPPET="export PROMPT_COMMAND='history -a' && export HISTFILE=/commandhistory/.bash_history" \
    && mkdir /commandhistory \
    && touch /commandhistory/.bash_history \
    && chown -R $USERNAME /commandhistory

ENV DEVCONTAINER=true

# ワークスペースとClaude設定ディレクトリ
RUN mkdir -p /workspace /home/node/.claude /home/node/.codex /home/node/.npm-global && \
    chown -R node:node /workspace /home/node/.claude /home/node/.codex /home/node/.npm-global

WORKDIR /workspace

USER node

# Claude Code / Codex CLI（上流の安定版を明示してインストール）
ENV NPM_CONFIG_PREFIX=/home/node/.npm-global
ENV PATH=/home/node/.npm-global/bin:$PATH
RUN npm install -g \
    @anthropic-ai/claude-code@${CLAUDE_CODE_VERSION} \
    @openai/codex@${CODEX_CLI_VERSION}

# ファイアウォールスクリプト
COPY init-firewall.sh /usr/local/bin/
USER root
RUN sed -i 's/\r$//' /usr/local/bin/init-firewall.sh && \
    chmod +x /usr/local/bin/init-firewall.sh && \
    echo "node ALL=(root) NOPASSWD: /usr/local/bin/init-firewall.sh" > /etc/sudoers.d/node-firewall && \
    chmod 0440 /etc/sudoers.d/node-firewall

USER node
