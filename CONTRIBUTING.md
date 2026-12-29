# 参与 Haoz Work 开发

普通问题请给出复现步骤、预期行为、实际行为和最小脱敏样例。涉及越权、敏感数据或凭据泄露时，请走[私密报告渠道](./SECURITY.md)。定位问题时请注明提交号、系统架构和使用的入口。

## 从干净检出验证

使用没有企业凭据的独立工作目录和本机 Docker。不要从生产环境复制 `.env`、Maven 私服配置、模型密钥或真实资料。首次运行需联网获取公开依赖和容器镜像。运行外部贡献的代码时使用隔离机器，勿连接有生产访问权的 Docker 守护进程。

[根仓工作流](./.github/workflows/verify.yml) 使用以下工具。Linux x64 是工作流目标，macOS 可用对应的本机二进制。

| 用途 | 准备项 |
|---|---|
| 公共工具 | Git、Bash、Python 3.9+、OpenSSL、Docker 与支持 `!override` 的 Compose v2、Gitleaks 8.24.3 |
| 后端 | JDK 17、Maven 3.9+ |
| Web | Node.js 24.22.1、Corepack、管理端 `pnpm@10.33.2`、员工端 `pnpm@11.4.0` |
| 员工端检查 | Bun 1.4.5、Helm 3.17.3、与 [client/constants.json](./client/constants.json) 一致的 OpenCode v1.18.33。将当前平台的 `opencode` 放在 PATH 中 |

从全新检出或已提交变更的干净分支运行。确保有完整 Git 历史并已更新基线。若从 fork 开发，请将 `origin/main` 改为实际目标分支的共同祖先提交。

```bash
corepack enable pnpm
(cd admin-web && pnpm --version)
(cd client && pnpm --version)
node scripts/ci.mjs --all --base origin/main
```

移除 `--all` 可按提交改动选择模块。公共配置、SQL、构建规则、跨模块基础设施及空差异执行全套。基线等于 HEAD 时没有待扫描的提交，正式验收需指定不同的真实祖先。脚本不会拉取和推送代码。

- 两端按锁文件安装，Web 检查跳过依赖安装脚本。公共许可检查读取员工端实际依赖，单独验证后端时也会安装员工端依赖。桌面原生打包有独立的安装及签名要求。
- 后端使用临时 PG17 与 Redis，不需要现有账号或库。生产打包会清理各模块的 `target`，请勿在同一目录同时运行开发服务或其他构建。测试报告需要留存时，单独执行 [隔离回归](./scripts/test-backend-isolated.sh) 并在脱敏后保存。
- 员工端执行本地侧车 E2E，不要求外部模型账号。生产编排只操作临时项目。全量验证会检查两端 Web 与后端 JAR，并用生产运行层实测 HTTPS 首装和重启。
- 出错时按日志中的步骤单独复跑。[README 的验收章节](./README.md#验收) 列出各模块命令。侧车问题可在 `client/` 运行 `pnpm run test:e2e`。不要直接粘贴会话、终端输出、原文或完整请求。

## 提交改动

1. 以一个问题为单位建分支，先写能复现问题的测试。检查现有同类实现及[项目约定](./AGENTS.md)，保持控制台与员工端的协议边界。
2. 保持改动集中，涉及配置、部署或行为变化时同步更新文档。新增依赖须核对分发许可及随附声明。保留客户端 MIT 边界。
3. 提交标题写清模块、变更目的和关联任务。PR 说明复现方法、修复范围、已跑检查、未验证项与回退方式。界面截图只用合成数据。
4. 等待根仓检查和维护者审阅。通过自动化检查不代表已获生产发布批准。

## 核对候选制品

全量检查结束后，在同一检出的 `.tmp/haoz-work.cdx.json` 查看 CycloneDX 1.6 清单。它记录提交、生产 JAR 内的实际组件、两端 Web 实际入包的依赖、许可名称和逐文件 SHA-256。Web 目录摘要取相对路径排序后的文件清单计算。临时的 `.tmp/maven-index.json` 只用于构建期匹配，不随包发布。

生产 JAR 的检查会读取实际打包的依赖。JUnit、Mockito、Spring 测试组件和测试代理等只能用于测试。遇到此类阻断时，用 Maven 的 `dependency:tree` 追溯引入路径，在实际使用它的模块声明 `test` 作用域，再重新打包。

交付时将三个制品放回对应提交的构建路径。通过独立可信渠道取得清单摘要，使用以下命令离线复核。不要从待验文件本身取摘要作为信任依据。

```bash
python3 scripts/release_inventory.py --bom .tmp/haoz-work.cdx.json --verify "$APPROVED_BOM_SHA256"
```

请保留随包许可及第三方声明，单独评估镜像基础层、桌面原生二进制、字体与素材。维护者应在发行记录中逐项注明告警涉及的组件、实际制品、复核人、结论和处置。摘要比对不能证明签名身份，也不能代替许可审查。


## 复跑本机 HTTPS 演练

有生产 JAR 和管理端 Web 构建结果后，可运行 `python3 scripts/production_smoke.py`。脚本为新 Compose 项目创建临时证书、管理员和首个组织，仅在回环地址开放一个随机 HTTPS 端口。它使用生产 Dockerfile 的最后一个阶段，复用当前制品，验证登录和管理 API，然后撤下引导配置重建服务。演练结束清理本轮镜像、容器和卷。

构建层联网安装、受信任域名、真实身份源、生产收件和签名镜像需要在实际交付环境另验。不要在真实数据卷上执行首装操作。

## 验证备份与恢复

`python3 scripts/restore_drill.py` 在无外网的两个临时 PG17 实例中演练。源库使用合成样本，冻结写入后执行冷备，销毁源实例后才创建目标库。目标实例只创建必要角色，依靠归档还原库及其权限，不运行首次安装 SQL。导入连接临时允许写入，复核时重新连接并检查默认只读。脚本对照四个 schema 的表内容、权限、序列、原件、定位清单、策略与内存中单独持有的三类演练密钥，注入差异后销毁隔离副本。

脚本只处理本轮生成的数据，不能用于备份真实部署。本机测得的秒数不作为生产恢复承诺。实际恢复还需从独立托管处取回对应密钥并验证解密，核对最近的撤权、删除和停用记录，验证引用与未决用量。核对期间隔离外发、重试和旧会话。发现差异时保留现场并暂停开放。

## 汇总试点数据

由获准人员将一个试点批次的观测值脱敏为 JSONL，通过标准输入交给 `node scripts/pilot-metrics.mjs`。一次处理一个有限批次，统计需要在内存中保留样本。以下是合成数据。

```bash
node scripts/pilot-metrics.mjs <<'SAMPLES'
{"scenario":"A08","run":"r1","stage":"first_token","ms":345,"ok":true}
{"scenario":"A08","run":"r1","stage":"turn","ms":1200,"ok":true,"attempts":1}
{"scenario":"A08","run":"r1","attempt":"q1","state":"reconciled","tokens":240,"currency":"CNY","cost":"0.012345"}
SAMPLES
```

- 场景为 A02 定向可用、A08 查证原文、A07 更新与撤回、A03 模板、A05 技能或 A06 完成核对。运行号 `run` 和调用编号 `attempt` 必须用批次内唯一的脱敏别名，只允许字母、数字、下划线与短横线。不要传入提示词、真实标识、邮件或请求头。
- 每次运行每个阶段保留一条计时。阶段可取 `ingest` 入库、`retrieve` 检索、`first_token` 首字、`turn` 整轮、`sync` 同步、`revoke` 撤权。使用整数毫秒。符合预期的拒绝访问记作成功。整轮另填独立核对的模型调用次数 `attempts`，包括重试。
- 每次调用只提供最终状态。币种为三位大写代码，金额用至多六位小数的字符串。已对账用 `reconciled`，估算用 `estimated`，确认免费用 `confirmed_free` 和零金额。待核实的 `unverified`、`unmetered`、`unpriced` 金额填 `null`，未知 Token 数也填 `null`。
- 耗时包含失败样本，P95 取升序第 ⌈0.95 × 样本数⌉ 项，错误率以 0 到 1 表示。缺场景、未观测阶段和整轮调用次数不符分别看 `missingScenarios`、`missingStages`、`unmatchedRuns`。结合场景适用性检查缺口，未核定目标时只报告观测值。
