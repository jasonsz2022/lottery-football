import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { dirname, resolve } from 'node:path'

const here = dirname(fileURLToPath(import.meta.url))
const read = path => readFileSync(resolve(here, path), 'utf8')
const app = read('../src/App.vue')
const service = read('../../src/main/java/com/eason/worldcup/service/OllamaAnalysisService.java')
const application = read('../../src/main/resources/application.yml')

test('Qwen 按钮显示 Qwen3.5 并使用新的 provider 标识', () => {
  assert.match(app, /aiAnalysisModel === 'ollama-qwen35'/)
  assert.match(app, /setAiAnalysisModel\('ollama-qwen35'\)">本地 Qwen3\.5<\/button>/)
})

test('新安装或无效历史值默认选中本地 Qwen3.5', () => {
  assert.match(app, /const defaultModel = 'ollama-qwen35'/)
  assert.match(app, /return defaultModel/)
})

test('旧 Qwen3 选择迁移到 Qwen3.5，其他两个历史选择继续有效', () => {
  assert.match(app, /savedModel === 'ollama-qwen3'/)
  assert.match(app, /setItem\('lottery-football-ai-model', 'ollama-qwen35'\)/)
  assert.match(app, /\['ollama-qwen35', 'ollama-deepseek-r1', 'deepseek-cloud'\]/)
})

test('后端将新旧 Qwen provider 均路由到配置模型，DeepSeek 路由保持不变', () => {
  assert.match(service, /"ollama-qwen35"\.equals\(provider\)/)
  assert.match(service, /"ollama-qwen3"\.equals\(provider\)/)
  assert.match(service, /analyzeWithOllama\("deepseek-r1:8b", userPrompt\)/)
  assert.match(service, /"deepseek-cloud"\.equals\(provider\)/)
  assert.match(service, /@Value\("\$\{ollama\.model:qwen3\.5:9b\}"\) String model/)
})

test('application.yml 默认 Ollama 模型为 qwen3.5:9b', () => {
  assert.match(application, /ollama:\s+[\s\S]*?model: qwen3\.5:9b/)
})
