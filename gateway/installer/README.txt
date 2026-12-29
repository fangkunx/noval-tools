﻿Noval Gateway 安装包 (v1.0.0)
==========================================================

目录结构
  app\gateway.jar          Spring Boot 程序
  config\application.yml   外部主配置（端口/数据库/日志/服务地址/七牛等）
  config\application-dev.yml  dev 覆盖（dev 数据库/详细日志/compose 模板）
  config\env.dev.bat       dev 环境变量（可选覆盖，默认全部注释）
  config\env.prod.bat      prod 环境变量（可选覆盖，默认全部注释）
  start.bat                启动器（双击选环境，或 start.bat dev|prod）
  start-dev.bat            直接以 dev 环境启动
  start-prod.bat           直接以 prod 环境启动
  install.bat              安装到本机并创建桌面/开始菜单快捷方式
  uninstall.bat            清理快捷方式
  data\                    运行期 H2 数据库
  logs\                    预留日志目录
  jre\                     可选：把 JRE/JDK 放这里，无需系统 Java

配置文件（直接改，无需重新打包）
  config\application.yml       所有环境共用的主配置
  config\application-dev.yml   仅 dev 环境加载，覆盖主配置同名项
  启动时 Spring Boot 自动加载启动目录下 config\ 中的配置，
  并覆盖 jar 内置的 application*.yml。

  优先级（高 -> 低）:
    命令行参数 > 系统环境变量 > config\env.*.bat > config\application*.yml > jar 内置

  常见改动位置:
    服务端口        server.port
    数据库路径      spring.datasource.url
    日志级别        logging.level.*
    服务地址        gateway.providers.*.base-url
    七牛云 OSS      gateway.qiniu.*
    compose 模板    gateway.compose.prompt-templates（dev 配置内）
  注意: QINIU 的 access-key / secret-key 不能为空，否则启动失败。

环境切换（dev / prod）
  dev : --spring.profiles.active=dev，用 gateway-db-dev，加载 application-dev.yml
  prod: 用 gateway-db，只加载 application.yml
  启动方式:
    双击 start.bat 选择环境，或 start.bat dev / start.bat prod

环境变量（可选）
  config\env.dev.bat / env.prod.bat 默认全部注释，不影响 YAML 配置。
  需要“环境变量优先”（CI、多机不同密钥）时，取消对应行注释并填写值；
  也可以直接设置系统环境变量（如 DEEPSEEK_API_KEY）。
  运行时变量:
    GATEWAY_PORT   临时覆盖端口（等价于 --server.port）
    JAVA_OPTS      JVM 参数（默认 -Xms256m -Xmx1024m）

快速开始
  1) 安装 Java 8 或更高版本（或把 JRE 放到 jre\ 目录）
  2) 按需修改 config\application*.yml
  3) 双击 start.bat
  4) 浏览器打开 http://localhost:8082/swagger-ui.html

数据
  数据库保存在 data\ 目录。卸载或迁移前请先停止服务并备份。

安装到本机
  双击 install.bat，按提示输入安装目录
  （默认 %LOCALAPPDATA%\NovalGateway），
  自动创建桌面与开始菜单快捷方式，无需管理员权限。

安全提示
  config\application*.yml 内含真实 API Key，请勿外传或上传到公共仓库。

重新打包（开发用）
  在 java 根目录执行：
    mvn -pl gateway -am package -DskipTests
  然后运行 gateway\installer\package.bat，
  产物输出到 gateway\build\noval-gateway-1.0.0-win64.zip。
