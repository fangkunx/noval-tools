@echo off
rem ==========================================================
rem  Noval Gateway - dev 环境变量（可选覆盖）
rem  由 start.bat dev 自动加载。
rem
rem  默认配置在 config\application.yml 与
rem  config\application-dev.yml 中，直接改 YAML 即可。
rem  本文件仅用于“环境变量优先”的场景：取消下面某行注释，
rem  即可覆盖 YAML 中的同名配置（适用于 CI / 多机部署）。
rem
rem  优先级: 命令行 > 系统环境变量 > 本文件 > YAML > jar 内置
rem ==========================================================

rem ---------- AI 服务密钥 ----------
rem set "OPENAI_API_KEY="
rem set "CLAUDE_API_KEY="
rem set "GOOGLE_API_KEY="
rem set "DEEPSEEK_API_KEY="
rem set "GRSAI_API_KEY="
rem set "KL_CHAT_API_KEY="
rem set "KL_IMAGE_API_KEY="
rem set "LK888_API_KEY="
rem set "ARK_API_KEY="

rem ---------- opencode ----------
rem set "OPENCODE_BASE_URL="
rem set "OPENCODE_PASSWORD="
rem set "OPENCODE_VARIANT="
rem set "OPENCODE_CONNECT_TIMEOUT_MS="
rem set "OPENCODE_READ_TIMEOUT_MS="
rem set "OPENCODE_MODEL_REFRESH_MS="

rem ---------- 七牛云 OSS ----------
rem set "QINIU_ACCESS_KEY="
rem set "QINIU_SECRET_KEY="
rem set "QINIU_BUCKET="
rem set "QINIU_DOMAIN="

rem ---------- LangSmith ----------
rem set "LANGSMITH_API_KEY="

rem ---------- 运行时 ----------
rem set "GATEWAY_PORT=8082"
rem set "JAVA_OPTS=-Xms256m -Xmx1024m"
