<!--
  * 企业知识库运营台（Dify / FastGPT 风格两层工作台）
  * 第一层：知识库卡片广场（搜索、可见范围筛选、新建/进入/删除）
  * 第二层：单库 3-Tab 工作台（文档管理 + 3 步上传分块预览 + 分块编辑与补录 QA | 召回测试 | 权限与设置）
-->
<template>
  <div class="kb-page">
    <!-- ==================== 第一层：知识库卡片广场 ==================== -->
    <template v-if="!activeKb">
      <div class="page-head">
        <div>
          <h1 class="page-title">企业知识库</h1>
        </div>
        <a-space wrap>
          <a-select v-model:value="selectedOrgId" show-search option-filter-prop="label" style="width: min(240px, 80vw)" placeholder="选择组织" @change="onOrgChange">
            <a-select-option v-for="org in orgList" :key="org.id" :value="org.id" :label="`${org.name} (${org.slug})`">
              {{ org.name }} ({{ org.slug }})
            </a-select-option>
          </a-select>
          <a-button :loading="loadingKbs" @click="loadKbs">刷新</a-button>
          <a-button v-if="rights.manage" type="primary" :disabled="!selectedOrgId" @click="openCreateModal">新建知识库</a-button>
        </a-space>
      </div>

      <div class="filter-strip">
        <a-space wrap>
          <a-input
            v-model:value="kbKeyword"
            placeholder="搜索知识库名称、编号或说明"
            allow-clear
            style="width: 280px"
            @pressEnter="loadKbs"
          />
          <a-segmented
            v-model:value="visibilityFilter"
            :options="[
              { label: '全部', value: 'all' },
              { label: '全员可见', value: 'all_members' },
              { label: '指定权限', value: 'restricted' },
            ]"
            @change="loadKbs"
          />
        </a-space>
        <span class="muted-text">共 {{ kbList.length }} 个知识库</span>
      </div>

      <a-spin :spinning="loadingKbs">
        <div class="kb-grid">
          <!-- 创建引导卡片 -->
          <div v-if="rights.manage" class="kb-card kb-create-card" @click="openCreateModal">
            <div class="create-plus">+</div>
            <div class="create-title">创建企业知识库</div>
            <div class="create-sub">支持 PDF / Word / Markdown / TXT，上传前可实时预览分段效果</div>
          </div>

          <!-- 知识库卡片 -->
          <div v-for="kb in kbList" :key="kb.id" class="kb-card" :class="{ readonly: !rights.manage }"
            :tabindex="rights.manage ? 0 : undefined" @keydown.enter.self="enterKb(kb)" @click="enterKb(kb)">
            <div class="kb-card-top">
              <div class="kb-icon-box" :class="kb.visibility === 'restricted' ? 'restricted' : 'public'">
                {{ (kb.name || '知').slice(0, 1) }}
              </div>
              <div class="kb-title-wrap">
                <div class="kb-name-row">
                  <span class="kb-name" :title="kb.name">{{ kb.name }}</span>
                </div>
                <div class="kb-code">{{ kb.kbNo }}</div>
              </div>
              <a-tag :color="kb.visibility === 'restricted' ? 'orange' : 'blue'" class="vis-tag">
                {{ kb.visibility === 'restricted' ? '指定权限' : '全员可见' }}
              </a-tag>
            </div>

            <div class="kb-desc-text">
              {{ kb.description || '暂无说明' }}
            </div>

            <div class="kb-meta-row">
              <span>{{ kb.docCount ?? 0 }} 份文档</span>
              <span class="dot-sep">·</span>
              <span>{{ kb.chunkCount ?? 0 }} 个分块</span>
              <span class="dot-sep">·</span>
              <span>{{ kb.embeddingModel ? '混合检索' : '关键词检索' }}</span>
            </div>

            <div class="kb-card-foot">
              <div class="foot-tags">
                <a-tag :color="kb.status === 'active' ? 'success' : 'default'">{{ kb.status === 'active' ? '已启用' : '已归档' }}</a-tag>
                <a-button v-if="rights.manage" type="link" size="small" @click.stop="enterKb(kb, 'settings')">访问范围</a-button>
                <span v-else>仅查询</span>
              </div>
              <a-popconfirm
                v-if="rights.manage && kb.status === 'archived'"
                title="确认删除该知识库及全部文档分块吗？"
                ok-text="删除"
                cancel-text="取消"
                @confirm.stop="handleDeleteKb(kb)"
              >
                <a-button type="link" danger size="small" @click.stop>删除</a-button>
              </a-popconfirm>
            </div>
          </div>
        </div>
      </a-spin>
    </template>

    <!-- ==================== 第二层：单库 3-Tab 工作台 ==================== -->
    <template v-else>
      <div class="workspace-head">
        <div class="ws-left">
          <a-tooltip title="返回知识库列表">
            <a-button type="text" class="back-btn" aria-label="返回列表" @click="leaveKb"><ArrowLeftOutlined /></a-button>
          </a-tooltip>
          <div>
            <div class="ws-title-row">
              <h2 class="ws-title">企业知识库</h2>
              <span v-if="activeTab !== 'docs'" class="muted-text">{{ activeKb.name }}</span>
              <a-tag v-if="activeKb.status === 'archived'">已归档</a-tag>
            </div>
          </div>
        </div>
        <a-space>
          <a-tooltip title="刷新"><a-button aria-label="刷新" type="text" @click="refreshActiveKb"><ReloadOutlined /></a-button></a-tooltip>
          <a-button v-if="activeTab === 'docs'" :disabled="activeKb.status !== 'active'" type="primary" @click="openUploadWizard()">
            <UploadOutlined />导入文档
          </a-button>
        </a-space>
      </div>

        <a-tabs v-model:activeKey="activeTab">
          <!-- ==================== Tab 1：文档管理 ==================== -->
          <a-tab-pane key="docs" tab="文档管理">
            <KbDocuments v-if="activeTab === 'docs'" :key="activeKb.id" :org="selectedOrgId" :kb="activeKb"
              :libraries="kbList" :audience="audience" :refresh="refreshKey" @library="enterKb" @replace="openUploadWizard"
              @manage="openChunkDrawer" @remove="handleDeleteDoc" @refresh="refreshActiveKb" />
          </a-tab-pane>

          <!-- ==================== Tab 2：召回测试 ==================== -->
          <a-tab-pane key="hit-test" tab="检索测试">
            <section v-if="activeTab === 'hit-test'" class="hit-test-layout">
              <div class="hit-params">
                知识库
                <a-select class="hit-library" aria-label="测试知识库" :value="activeKb.id"
                  :options="kbList.map(k => ({ label: k.name, value: k.id }))" @change="switchTestLibrary" />
                <a-select aria-label="检索模式" v-model:value="hitMode" style="width: 124px">
                  <a-select-option value="hybrid">混合检索</a-select-option>
                  <a-select-option value="keyword">关键词检索</a-select-option>
                  <a-select-option value="vector">语义向量</a-select-option>
                </a-select>
                <label>返回条数 <a-input-number aria-label="返回条数" v-model:value="hitTopK" :min="1" :max="20" :precision="0" /></label>
              </div>
              <form class="hit-search" @submit.prevent="runHitTest">
                <a-input v-model:value="hitQuery" aria-label="检索词" :maxlength="6000" allow-clear placeholder="输入关键词或问题" />
                <a-button type="primary" html-type="submit" :disabled="!canTest" :loading="runningHitTest"><SearchOutlined />检索测试</a-button>
              </form>
              <p class="muted-text">后台管理{{ hitData ? ` · ${hitData.operator}` : '' }} · {{ activeKb.name }} ·
                {{ activeKb.status === 'active' ? '已发布版本' : '已归档，无法检索' }}
                <template v-if="hitData"> · {{ formatRetrievalMode(hitData.retrievalMode) }}</template>
              </p>
              <a-alert v-if="hitError" type="warning" show-icon :message="hitError">
                <template #action><a-button type="link" size="small" @click="runHitTest">重试</a-button></template>
              </a-alert>
              <a-skeleton v-else-if="runningHitTest" active />
              <template v-else-if="hitData">
                <h3 aria-live="polite">命中 {{ hitData.hits.length }} 个段落</h3>
                <a-empty v-if="!hitData.hits.length" description="当前库没有匹配的已发布段落" />
                <button v-for="item in hitData.hits" :key="item.chunkId" class="hit-row" type="button"
                  :disabled="!item.locator" @click="hitSource = item">
                  <span class="hit-file">{{ item.fileName }} · {{ item.sourceVersion }} · {{ item.locator || '补录线索，无法核对原文' }}
                    <template v-if="item.sectionTitle"> · {{ item.sectionTitle }}</template>
                  </span>
                  <ExportOutlined v-if="item.locator" aria-label="查看原文" />
                  <span class="hit-content">{{ item.question ? `问：${item.question}\n` : '' }}{{ item.content }}</span>
                  <small class="muted-text">
                    <template v-if="item.vectorScore">向量 {{ item.vectorScore }} · </template>
                    <template v-if="item.keywordScore">关键词 {{ item.keywordScore }} · </template>
                    融合 {{ item.rrfScore }}<template v-if="item.rerankScore != null"> · 重排 {{ item.rerankScore }}</template>
                  </small>
                </button>
              </template>
              <KbDocumentSource :org="selectedOrgId" :kb="activeKb.id" :target="hitSource" @close="hitSource = null" />
            </section>
          </a-tab-pane>

          <a-tab-pane key="settings" tab="访问范围">
            <KbAccessPanel v-if="activeTab === 'settings'" :key="`${selectedOrgId}:${activeKb.id}:${activeKb.revision}:${refreshKey}`"
              :org-id="selectedOrgId" :kb="activeKb" :directory="rights.directory"
              @changed="applySavedKb" @reload="refreshActiveKb" />
            <a-collapse ghost>
            <a-collapse-panel key="configuration" header="知识库设置">
            <a-form :model="settingsForm" layout="vertical" class="settings-form">
              <div class="setting-section">
                <div class="section-title">基础信息与默认分段</div>
                <a-row :gutter="16">
                  <a-col :xs="24" :md="12">
                    <a-form-item label="知识库名称" required>
                      <a-input v-model:value="settingsForm.name" :maxlength="100" />
                    </a-form-item>
                  </a-col>
                  <a-col :xs="24" :md="12">
                    <a-form-item label="自定义分段分隔符（可选）">
                      <a-input v-model:value="settingsForm.chunkSeparator" placeholder="留空按自然段与标题自动切分，例如 ---" />
                    </a-form-item>
                  </a-col>
                </a-row>
                <a-form-item label="简介说明">
                  <a-textarea v-model:value="settingsForm.description" :rows="2" placeholder="说明该知识库包含哪些制度或文档" />
                </a-form-item>
                <a-row :gutter="16">
                  <a-col :xs="12" :md="6">
                    <a-form-item label="默认分段长度（字）">
                      <a-input-number v-model:value="settingsForm.chunkSize" :min="100" :max="4000" style="width: 100%" />
                    </a-form-item>
                  </a-col>
                  <a-col :xs="12" :md="6">
                    <a-form-item label="默认重叠字数">
                      <a-input-number v-model:value="settingsForm.chunkOverlap" :min="0" :max="500" style="width: 100%" />
                    </a-form-item>
                  </a-col>
                </a-row>
              </div>

              <div v-if="rights.providers" class="setting-section">
                <div class="section-title">向量与精排模型（可选）</div>
                <a-row :gutter="16">
                  <a-col :xs="24" :md="8">
                    <a-form-item label="向量模型服务商">
                      <a-select v-model:value="settingsForm.embeddingProviderId" allow-clear placeholder="留空仅走关键词检索">
                        <a-select-option v-for="p in providerList" :key="p.id" :value="p.id">
                          {{ p.name }} ({{ p.protocol }})
                        </a-select-option>
                      </a-select>
                    </a-form-item>
                  </a-col>
                  <a-col :xs="24" :md="8">
                    <a-form-item label="向量模型名称">
                      <a-input v-model:value="settingsForm.embeddingModel" placeholder="例如 text-embedding-3-small / bge-m3" />
                    </a-form-item>
                  </a-col>
                  <a-col :xs="24" :md="8">
                    <a-form-item label="QA 提炼模型别名（可选）">
                      <a-input v-model:value="settingsForm.qaModelAlias" placeholder="留空自动选组织默认对话模型" />
                    </a-form-item>
                  </a-col>
                </a-row>
                <a-row :gutter="16">
                  <a-col :xs="24" :md="8">
                    <a-form-item label="精排 Rerank 服务商（可选）">
                      <a-select v-model:value="settingsForm.rerankProviderId" allow-clear placeholder="留空使用 RRF 融合排序">
                        <a-select-option v-for="p in providerList" :key="p.id" :value="p.id">
                          {{ p.name }}
                        </a-select-option>
                      </a-select>
                    </a-form-item>
                  </a-col>
                  <a-col :xs="24" :md="8">
                    <a-form-item label="Rerank 模型名称（可选）">
                      <a-input v-model:value="settingsForm.rerankModel" placeholder="例如 bge-reranker-v2-m3" />
                    </a-form-item>
                  </a-col>
                  <a-col :xs="24" :md="8" class="reindex-col">
                    <a-popconfirm
                      title="更换向量模型后需重建全库分块向量，确认立即重建？"
                      ok-text="立即重建"
                      cancel-text="取消"
                      @confirm="handleReindexKb"
                    >
                      <a-button :loading="reindexing" :disabled="!settingsForm.embeddingModel">重建全库向量</a-button>
                    </a-popconfirm>
                  </a-col>
                </a-row>
              </div>

              <div class="setting-section">
                <div class="section-title">桌面客户端内置 MCP 接入</div>
                <div class="mcp-switch-row">
                  <div>
                    <div class="mcp-title">允许桌面客户端通过内置 MCP 自动检索本知识库</div>
                    <div class="mcp-sub">受组织策略和当前成员权限限制。</div>
                  </div>
                  <a-switch v-model:checked="settingsForm.mcpEnabled" />
                </div>
              </div>

              <div class="setting-actions">
                <a-button type="primary" :loading="savingSettings" @click="saveKbSettings">保存设置</a-button>
              </div>
            </a-form>
            </a-collapse-panel>
            </a-collapse>
          </a-tab-pane>
        </a-tabs>
    </template>

    <!-- ==================== 新建知识库弹窗 ==================== -->
    <a-modal
      v-model:open="createModalOpen"
      title="新建企业知识库"
      :confirm-loading="creatingKb"
      width="560px"
      @ok="submitCreateKb"
    >
      <a-form :model="createForm" layout="vertical">
        <a-form-item label="知识库名称" required>
          <a-input v-model:value="createForm.name" placeholder="例如：财务与报销制度库、研发接口规范库" :maxlength="100" />
        </a-form-item>
        <a-form-item label="简介说明">
          <a-textarea v-model:value="createForm.description" :rows="2" placeholder="简单说明适用部门与文档范围" />
        </a-form-item>
        <a-alert type="info" show-icon class="mb-12" message="新库默认无人可读，创建后可在访问范围中授权。" />
        <a-row :gutter="12">
          <a-col :span="12">
            <a-form-item label="默认分段长度（字）">
              <a-input-number v-model:value="createForm.chunkSize" :min="100" :max="4000" style="width: 100%" />
            </a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item label="默认重叠字数">
              <a-input-number v-model:value="createForm.chunkOverlap" :min="0" :max="500" style="width: 100%" />
            </a-form-item>
          </a-col>
        </a-row>
      </a-form>
    </a-modal>

    <!-- ==================== FastGPT 风格 3 步上传与分块预览向导 ==================== -->
    <a-modal
      v-model:open="uploadWizardOpen"
      :title="replacement ? '更新文档版本' : '导入文档'"
      :closable="!uploadingDoc"
      :keyboard="!uploadingDoc"
      width="760px"
      :footer="null"
      :mask-closable="false"
    >
      <div class="upload-target">{{ activeKb?.name }} · {{ audience }}</div>
      <a-alert v-if="replacement" type="warning" show-icon class="mb-16"
        :message="`替换 ${replacement.fileName}（${replacement.sourceVersion}）`"
        description="发布后，历史引用会失效。解析失败时原版本继续有效。" />
      <a-steps :current="uploadStep" size="small" class="mb-20" responsive>
        <a-step title="选择文件与模式" />
        <a-step title="分段调参与预览" />
        <a-step title="确认入库" />
      </a-steps>

      <!-- Step 1 -->
      <div v-if="uploadStep === 0" class="wizard-body">
        <a-upload-dragger
          :before-upload="handlePickFile"
          :show-upload-list="false"
          :multiple="!replacement"
          :disabled="uploadingDoc"
          accept=".md,.txt,.pdf,.docx,.xlsx,.csv,.pptx"
        >
          <p class="upload-title">
            {{ replacement ? '选择新版本文件' : uploadForm.files.length > 0 ? `已选择 ${uploadForm.files.length} 个文件（点击可继续追加）` : '选择或拖入文件' }}
          </p>
          <p class="upload-sub">
            PDF、DOCX、XLSX、CSV、PPTX、MD、TXT，单文件 ≤ 20 MiB{{ replacement ? '' : '，单批最多 10 个' }}
          </p>
        </a-upload-dragger>

        <div v-if="uploadForm.files.length > 0" class="picked-files-box">
          <div v-for="(f, idx) in uploadForm.files" :key="`${f.name}-${idx}`" class="picked-file-row">
            <span>{{ f.name }} <span class="muted-text">({{ formatBytes(f.size) }})</span>
              <span v-if="uploadErrors.get(f)" class="file-error">{{ uploadErrors.get(f) }}</span>
            </span>
            <a-button type="link" size="small" danger :disabled="uploadingDoc" @click="removePickedFile(idx)">移除</a-button>
          </div>
        </div>

        <div class="mode-cards">
          <div
            class="mode-card"
            :class="{ active: uploadForm.processMode === 'direct' }"
            @click="uploadForm.processMode = 'direct'"
          >
            <div class="mode-title">原文直接分块（推荐）</div>
            <div class="mode-desc">保留页段和表头。已配置向量模型时可能产生模型费用。</div>
          </div>
          <div
            class="mode-card"
            :class="{ active: uploadForm.processMode === 'qa' }"
            @click="uploadForm.processMode = 'qa'"
          >
            <div class="mode-title">QA 问答对提炼</div>
            <div class="mode-desc">自动将制度条文拆解为“问题 + 答案”结构，后台异步处理不卡顿</div>
          </div>
        </div>

        <div class="wizard-foot">
          <a-button :disabled="uploadingDoc" @click="uploadWizardOpen = false">取消</a-button>
          <a-button
            v-if="uploadForm.files.length === 1"
            :loading="previewLoading"
            :disabled="uploadingDoc"
            @click="goToPreviewStep"
          >
            预览分段效果
          </a-button>
          <a-button
            type="primary"
            :disabled="uploadForm.files.length === 0 || previewLoading"
            :loading="uploadingDoc"
            @click="submitUploadDoc"
          >
            {{ replacement ? '确认发布' : uploadForm.files.length > 1 ? `批量异步入库（${uploadForm.files.length} 个文件）` : '直接异步入库' }}
          </a-button>
        </div>
      </div>

      <!-- Step 2 -->
      <div v-else-if="uploadStep === 1" class="wizard-body">
        <div class="preview-controls">
          <a-space wrap>
            <span>分段长度</span>
            <a-input-number v-model:value="uploadForm.chunkSize" :min="100" :max="4000" style="width: 96px" />
            <span>重叠字数</span>
            <a-input-number v-model:value="uploadForm.chunkOverlap" :min="0" :max="500" style="width: 86px" />
            <span>分隔符</span>
            <a-input v-model:value="uploadForm.separator" placeholder="默认自动分段" style="width: 140px" />
            <a-button :loading="previewLoading" @click="fetchChunkPreview">重新预览</a-button>
          </a-space>
          <span class="muted-text">预计共 {{ previewData.totalChunks }} 块（展示前 {{ previewData.previewCount }} 块）</span>
        </div>

        <a-spin :spinning="previewLoading">
          <div class="preview-list">
            <div v-for="(c, idx) in previewData.chunks" :key="idx" class="preview-item">
              <div class="preview-head">
                <span class="rank-badge">#{{ idx + 1 }}</span>
                <span v-if="c.sectionTitle" class="preview-sec">{{ c.sectionTitle }}</span>
                <span v-if="c.pageNumber" class="muted-text">第 {{ c.pageNumber }} 页</span>
                <span class="muted-text">{{ c.charCount }} 字</span>
              </div>
              <div class="preview-content">{{ c.content }}</div>
            </div>
          </div>
        </a-spin>

        <div class="wizard-foot">
          <a-button @click="uploadStep = 0">上一步</a-button>
          <a-button type="primary" @click="uploadStep = 2">下一步：确认入库</a-button>
        </div>
      </div>

      <!-- Step 3 -->
      <div v-else class="wizard-body">
        <a-descriptions bordered :column="2" size="small">
          <a-descriptions-item label="待上传文件">{{ uploadForm.file?.name }}</a-descriptions-item>
          <a-descriptions-item label="目标知识库">{{ activeKb?.name }}</a-descriptions-item>
          <a-descriptions-item label="处理模式">{{ uploadForm.processMode === 'qa' ? 'QA 问答对提炼' : '原文直接分块' }}</a-descriptions-item>
          <a-descriptions-item label="预计分块数">{{ previewData.totalChunks }} 块</a-descriptions-item>
          <a-descriptions-item label="分段长度 / 重叠">{{ uploadForm.chunkSize }} / {{ uploadForm.chunkOverlap }} 字</a-descriptions-item>
          <a-descriptions-item label="重复文档策略">保留原有文档</a-descriptions-item>
        </a-descriptions>

        <div class="wizard-foot">
          <a-button @click="uploadStep = 1">返回调参</a-button>
          <a-button type="primary" :loading="uploadingDoc" @click="submitUploadDoc">{{ replacement ? '确认发布' : '确认并入库' }}</a-button>
        </div>
      </div>
    </a-modal>

    <!-- ==================== 分块查看、微调与手工补录 QA 抽屉 ==================== -->
    <a-drawer
      v-model:open="chunkDrawerOpen"
      :title="`分块管理 · ${activeDoc?.fileName || ''}`"
      width="min(680px, 100vw)"
    >
      <template #extra>
        <a-button type="primary" size="small" @click="openAddChunkModal">手工补录分块 / QA</a-button>
      </template>

      <a-spin :spinning="loadingChunks">
        <a-empty v-if="!loadingChunks && chunkList.length === 0" description="暂无分块" />
        <div class="chunk-list">
          <div v-for="chunk in chunkList" :key="chunk.id" class="chunk-item" :class="{ disabled: !chunk.enabled }">
            <div class="chunk-head">
              <a-space size="small">
                <span class="rank-badge">#{{ chunk.chunkIndex + 1 }}</span>
                <a-tag v-if="chunk.chunkType === 'qa'" color="purple">QA</a-tag>
                <a-tag v-else color="default">文本</a-tag>
                <span v-if="chunk.sectionTitle" class="muted-text">{{ chunk.sectionTitle }}</span>
                <span v-if="chunk.pageNumber" class="muted-text">第 {{ chunk.pageNumber }} 页</span>
                <span class="muted-text">{{ chunk.charCount }} 字</span>
              </a-space>
              <a-space size="small">
                <a-switch
                  :checked="chunk.enabled"
                  size="small"
                  checked-children="启用"
                  un-checked-children="停用"
                  @change="(val: boolean) => toggleChunkEnabled(chunk, val)"
                />
                <a-button type="link" size="small" @click="openEditChunkModal(chunk)">编辑</a-button>
                <a-popconfirm title="确认删除该分块？" ok-text="删除" cancel-text="取消" @confirm="handleDeleteChunk(chunk)">
                  <a-button type="link" danger size="small">删除</a-button>
                </a-popconfirm>
              </a-space>
            </div>
            <div v-if="chunk.question" class="qa-question">问：{{ chunk.question }}</div>
            <div class="chunk-body">{{ chunk.content }}</div>
          </div>
        </div>
      </a-spin>
    </a-drawer>

    <!-- ==================== 新增/编辑分块弹窗 ==================== -->
    <a-modal
      v-model:open="chunkModalOpen"
      :title="editingChunk ? '编辑分块内容' : '手工补录分块 / QA'"
      :confirm-loading="savingChunk"
      @ok="submitChunkModal"
    >
      <a-form :model="chunkForm" layout="vertical">
        <a-form-item v-if="!editingChunk" label="分块类型">
          <a-radio-group v-model:value="chunkForm.chunkType">
            <a-radio value="qa">QA 问答对（高精准匹配）</a-radio>
            <a-radio value="text">普通文本段落</a-radio>
          </a-radio-group>
        </a-form-item>
        <a-form-item v-if="chunkForm.chunkType === 'qa'" label="标准问题" required>
          <a-input v-model:value="chunkForm.question" placeholder="例如：出差住宿发票抬头怎么开？" />
        </a-form-item>
        <a-form-item label="章节标题（可选）">
          <a-input v-model:value="chunkForm.sectionTitle" placeholder="例如：第三章 住宿报销标准" />
        </a-form-item>
        <a-form-item :label="chunkForm.chunkType === 'qa' ? '标准答案' : '分块正文'" required>
          <a-textarea v-model:value="chunkForm.content" :rows="5" placeholder="输入准确正文内容，保存后如已配向量模型将自动重算向量" />
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, onBeforeUnmount, reactive, ref, watch } from 'vue';
import { ArrowLeftOutlined, ExportOutlined, ReloadOutlined, SearchOutlined, UploadOutlined } from '@ant-design/icons-vue';
import KbAccessPanel from './kb-access-panel.vue';
import KbDocuments from './kb-documents.vue';
import KbDocumentSource from './kb-document-source.vue';
import { message } from 'ant-design-vue';
import { openworkAdminApi } from '/@/api/business/openwork/openwork-admin-api';

const orgList = ref<any[]>([]);
const selectedOrgId = ref<string>('');
const rights = reactive({ manage: false, directory: false, providers: false });
const refreshKey = ref(0);
const providerList = ref<any[]>([]);

// 第一层：卡片广场状态
const loadingKbs = ref(false);
const kbList = ref<any[]>([]);
const kbKeyword = ref('');
const visibilityFilter = ref('all');

// 第二层：单库工作台状态
const activeKb = ref<any | null>(null);
const activeTab = ref('docs');
const replacement = ref<any>(null);
const audience = computed(() => {
  const kb = activeKb.value;
  if (!kb || kb.status !== 'active') return '已归档';
  if (kb.visibility === 'all_members') return '组织全员可访问';
  const labels = { admin: '管理员', owner: '所有者', member: '普通成员' };
  const parts = (kb.roles || []).map((r: keyof typeof labels) => labels[r]);
  if (!Array.isArray(kb.userIds)) parts.push('个人范围受限');
  else if (kb.userIds.length) parts.push(`指定 ${kb.userIds.length} 人`);
  return parts.length ? parts.join('、') : '暂未授权任何成员';
});

// 新建知识库弹窗
const createModalOpen = ref(false);
const creatingKb = ref(false);
const createForm = reactive({
  name: '',
  description: '',
  visibility: 'restricted',
  chunkSize: 500,
  chunkOverlap: 80,
});

// 3 步上传与分块预览
const uploadWizardOpen = ref(false);
const uploadStep = ref(0);
const previewLoading = ref(false);
const uploadingDoc = ref(false);
const uploadErrors = reactive(new Map<File, string>());
const uploadForm = reactive<{
  file: File | null;
  files: File[];
  processMode: 'direct' | 'qa';
  chunkSize: number;
  chunkOverlap: number;
  separator: string;
}>({
  file: null,
  files: [],
  processMode: 'direct',
  chunkSize: 500,
  chunkOverlap: 80,
  separator: '',
});
const previewData = reactive<{ totalChunks: number; previewCount: number; chunks: any[] }>({
  totalChunks: 0,
  previewCount: 0,
  chunks: [],
});

// 分块抽屉与编辑弹窗
const chunkDrawerOpen = ref(false);
const activeDoc = ref<any | null>(null);
const loadingChunks = ref(false);
const chunkList = ref<any[]>([]);
const chunkModalOpen = ref(false);
const savingChunk = ref(false);
const editingChunk = ref<any | null>(null);
const chunkForm = reactive({
  chunkType: 'qa',
  question: '',
  sectionTitle: '',
  content: '',
});

// 召回测试
const hitQuery = ref('');
const hitMode = ref('hybrid');
const hitTopK = ref(5);
const runningHitTest = ref(false);
type Hit = {
  kbId: string; documentId: string; chunkId: string; sourceVersion: string; fileName: string; content: string;
  locator?: string; question?: string; sectionTitle?: string; vectorScore: number; keywordScore: number;
  rrfScore: number; rerankScore?: number;
};
const hitData = ref<{ operator: string; retrievalMode: string; hits: Hit[] } | null>(null);
const hitSource = ref<Hit | null>(null);
const hitError = ref('');
const canTest = computed(() => rights.manage && activeKb.value?.status === 'active' && !!hitQuery.value.trim()
  && Number.isInteger(hitTopK.value) && hitTopK.value >= 1 && hitTopK.value <= 20);
let hitRequest: AbortController | undefined;

// 权限与设置表单
const savingSettings = ref(false);
const reindexing = ref(false);
const settingsForm = reactive({
  name: '',
  description: '',
  chunkSize: 500,
  chunkOverlap: 80,
  chunkSeparator: '',
  embeddingProviderId: undefined as string | undefined,
  embeddingModel: '',
  rerankProviderId: undefined as string | undefined,
  rerankModel: '',
  qaModelAlias: '',
  mcpEnabled: true,
});

/** 只加载实际角色允许的组织和操作。 */
async function initPage() {
  try {
    const { data } = await openworkAdminApi.kbContext();
    rights.manage = data.manage === true;
    rights.directory = data.directory === true;
    rights.providers = data.providers === true;
    orgList.value = data.organizations || [];
    if (orgList.value.length > 0 && !selectedOrgId.value) {
      selectedOrgId.value = orgList.value[0].id;
    }
    if (selectedOrgId.value) {
      await onOrgChange();
    }
  } catch (e: any) {
    message.error(e?.message || '加载组织列表失败');
  }
}

async function onOrgChange() {
  uploadWizardOpen.value = false;
  uploadForm.files = [];
  uploadForm.file = null;
  uploadErrors.clear();
  activeKb.value = null;
  kbList.value = [];
  providerList.value = [];
  await Promise.all([loadKbs(), loadOrgMeta()]);
}

async function loadOrgMeta() {
  const orgId = selectedOrgId.value;
  if (!orgId || !rights.providers) return;
  try {
    const res = await openworkAdminApi.listProviders(orgId);
    if (orgId === selectedOrgId.value) providerList.value = res.data || [];
  } catch {
    // 非核心元信息加载失败不阻断页面
  }
}

let listRequest = 0;
async function loadKbs() {
  if (!selectedOrgId.value) return;
  const request = ++listRequest;
  loadingKbs.value = true;
  try {
    const res = await openworkAdminApi.listKbs(selectedOrgId.value, {
      keyword: activeKb.value ? undefined : kbKeyword.value || undefined,
      visibility: activeKb.value ? 'all' : visibilityFilter.value,
    });
    if (request === listRequest) kbList.value = res.data || [];
  } catch (e: any) {
    message.error(e?.message || '加载知识库列表失败');
  } finally {
    if (request === listRequest) loadingKbs.value = false;
  }
}

function openCreateModal() {
  if (!selectedOrgId.value) {
    message.warning('请先选择组织');
    return;
  }
  Object.assign(createForm, {
    name: '',
    description: '',
    visibility: 'restricted',
    chunkSize: 500,
    chunkOverlap: 80,
  });
  createModalOpen.value = true;
}

async function submitCreateKb() {
  if (!createForm.name.trim()) {
    message.warning('请填写知识库名称');
    return;
  }
  creatingKb.value = true;
  try {
    const res = await openworkAdminApi.createKb(selectedOrgId.value, { ...createForm });
    message.success('知识库已创建');
    createModalOpen.value = false;
    await loadKbs();
    if (res.data) {
      enterKb(res.data);
    }
  } catch (e: any) {
    message.error(e?.message || '创建失败');
  } finally {
    creatingKb.value = false;
  }
}

async function handleDeleteKb(kb: any) {
  try {
    await openworkAdminApi.deleteKb(selectedOrgId.value, kb.id, kb.revision);
    message.success('已删除知识库');
    await loadKbs();
  } catch (e: any) {
    message.error(e?.message || '删除失败');
  }
}

function enterKb(kb: any, tab = 'docs') {
  if (!rights.manage) return;
  activeDoc.value = null;
  chunkList.value = [];
  chunkDrawerOpen.value = false;
  if (!activeKb.value && (kbKeyword.value || visibilityFilter.value !== 'all')) {
    kbKeyword.value = '';
    visibilityFilter.value = 'all';
    loadKbs();
  }
  activeKb.value = kb;
  activeTab.value = tab;
  hitQuery.value = '';
  syncSettingsForm(kb);
}

function leaveKb() {
  activeKb.value = null;
  loadKbs();
}

function syncSettingsForm(kb: any) {
  Object.assign(settingsForm, {
    name: kb.name || '',
    description: kb.description || '',
    chunkSize: kb.chunkSize || 500,
    chunkOverlap: kb.chunkOverlap ?? 80,
    chunkSeparator: kb.chunkSeparator || '',
    embeddingProviderId: kb.embeddingProviderId || undefined,
    embeddingModel: kb.embeddingModel || '',
    rerankProviderId: kb.rerankProviderId || undefined,
    rerankModel: kb.rerankModel || '',
    qaModelAlias: kb.qaModelAlias || '',
    mcpEnabled: kb.mcpEnabled !== false,
  });
}

/** 仅接受当前打开的库的保存结果。 */
function applySavedKb(kb: any) {
  if (!kb || activeKb.value?.id !== kb.id) return;
  activeKb.value = kb;
  syncSettingsForm(kb);
  refreshKey.value++;
}

async function refreshActiveKb() {
  const id = activeKb.value?.id;
  await loadKbs();
  if (activeKb.value && id === activeKb.value.id) {
    const latest = kbList.value.find((k) => k.id === activeKb.value.id);
    if (latest) {
      applySavedKb(latest);
    } else {
      activeKb.value = null;
      return;
    }
  }
}

// ---------- 单/批量上传与预览 ----------
function openUploadWizard(previous?: any) {
  replacement.value = previous ? { ...previous, revision: activeKb.value.revision } : null;
  uploadStep.value = 0;
  uploadForm.file = null;
  uploadForm.files = [];
  uploadForm.processMode = previous?.processMode || 'direct';
  uploadForm.chunkSize = previous?.chunkSize || activeKb.value?.chunkSize || 500;
  uploadForm.chunkOverlap = previous?.chunkOverlap ?? activeKb.value?.chunkOverlap ?? 80;
  uploadForm.separator = activeKb.value?.chunkSeparator || '';
  uploadErrors.clear();
  previewData.totalChunks = 0;
  previewData.previewCount = 0;
  previewData.chunks = [];
  uploadWizardOpen.value = true;
}

function handlePickFile(file: File) {
  if (uploadingDoc.value) return false;
  if (!file.size || file.size > 20 * 1024 * 1024) {
    message.warning('文件大小须大于零且不超过 20 MiB');
    return false;
  }
  if (!/\.(pdf|docx|xlsx|csv|pptx|md|txt)$/i.test(file.name)) {
    message.warning('不支持此文件类型');
    return false;
  }
  if (uploadForm.files.length >= 10) {
    message.warning('单次最多批量选择 10 个文件');
    return false;
  }
  uploadForm.files = replacement.value ? [file] : [...uploadForm.files, file];
  uploadForm.file = uploadForm.files[0] || null;
  return false;
}

function removePickedFile(index: number) {
  uploadErrors.delete(uploadForm.files[index]);
  uploadForm.files.splice(index, 1);
  uploadForm.file = uploadForm.files[0] || null;
}

async function goToPreviewStep() {
  if (!uploadForm.file) return;
  const ok = await fetchChunkPreview();
  if (ok) {
    uploadStep.value = 1;
  }
}

async function fetchChunkPreview(): Promise<boolean> {
  if (!uploadForm.file || !activeKb.value) return false;
  previewLoading.value = true;
  try {
    const fd = new FormData();
    fd.append('file', uploadForm.file);
    fd.append('chunkSize', String(uploadForm.chunkSize));
    fd.append('chunkOverlap', String(uploadForm.chunkOverlap));
    if (uploadForm.separator) {
      fd.append('separator', uploadForm.separator);
    }
    const res = await openworkAdminApi.previewKbChunks(selectedOrgId.value, activeKb.value.id, fd);
    const data = res.data || {};
    previewData.totalChunks = data.totalChunks || 0;
    previewData.previewCount = data.previewCount || 0;
    previewData.chunks = data.chunks || [];
    return true;
  } catch (e: any) {
    message.error(e?.message || '分块预览失败');
    return false;
  } finally {
    previewLoading.value = false;
  }
}

/** 每件单独提交，部分失败只保留未入队的文件。 */
async function submitUploadDoc() {
  if (uploadingDoc.value || !uploadForm.files.length || !activeKb.value) return;
  const org = selectedOrgId.value;
  const kb = activeKb.value.id;
  const batch = { ...uploadForm };
  const failed: File[] = [];
  const current = () => org === selectedOrgId.value && activeKb.value?.id === kb && uploadWizardOpen.value;
  uploadErrors.clear();
  uploadingDoc.value = true;
  try {
    for (const file of batch.files) {
      if (!current()) return;
      const fd = new FormData();
      fd.append('file', file);
      if (replacement.value) {
        fd.append('replacesDocumentId', replacement.value.id);
        fd.append('expectedRevision', replacement.value.revision);
      }
      fd.append('processMode', batch.processMode);
      fd.append('chunkSize', String(batch.chunkSize));
      fd.append('chunkOverlap', String(batch.chunkOverlap));
      if (batch.separator) fd.append('separator', batch.separator);
      try {
        const res = await openworkAdminApi.uploadKbDocumentAsync(org, kb, fd);
        if (!res.data?.id) throw new Error('未收到入队确认，请刷新核对');
      } catch (e: any) {
        if (!current()) return;
        failed.push(file);
        uploadErrors.set(file, e?.data?.msg || e?.msg || e?.message || '提交失败，请检查文件并重试');
        if (e?.data?.code === 30901) {
          uploadWizardOpen.value = false;
          await refreshActiveKb();
          return;
        }
      }
    }
    if (!current()) return;
    const count = batch.files.length - failed.length;
    uploadForm.files = failed;
    uploadForm.file = failed[0] || null;
    if (failed.length) {
      uploadStep.value = 0;
      message.warning(`已入队 ${count} 个，${failed.length} 个未提交`);
    } else {
      message.success(`已入队 ${count} 个，正在解析`);
      uploadWizardOpen.value = false;
    }
    if (count) await refreshActiveKb();
  } finally {
    uploadingDoc.value = false;
  }
}

async function handleDeleteDoc(doc: any) {
  try {
    await openworkAdminApi.deleteKbDocument(selectedOrgId.value, activeKb.value.id, doc.id);
    message.success('已删除文档');
    await refreshActiveKb();
  } catch (e: any) {
    message.error(e?.message || '删除文档失败');
  }
}

// ---------- 分块抽屉 ----------
async function openChunkDrawer(doc: any) {
  activeDoc.value = doc;
  chunkDrawerOpen.value = true;
  await loadChunks();
}

async function loadChunks() {
  if (!activeKb.value || !activeDoc.value) return;
  const target = activeDoc.value;
  chunkList.value = [];
  loadingChunks.value = true;
  try {
    const res = await openworkAdminApi.listKbChunks(selectedOrgId.value, activeKb.value.id, activeDoc.value.id);
    if (activeDoc.value === target) chunkList.value = res.data || [];
  } catch (e: any) {
    message.error(e?.message || '加载分块失败');
  } finally {
    if (activeDoc.value === target) loadingChunks.value = false;
  }
}

function openAddChunkModal() {
  editingChunk.value = null;
  Object.assign(chunkForm, { chunkType: 'qa', question: '', sectionTitle: '', content: '' });
  chunkModalOpen.value = true;
}

function openEditChunkModal(chunk: any) {
  editingChunk.value = chunk;
  Object.assign(chunkForm, {
    chunkType: chunk.chunkType || 'text',
    question: chunk.question || '',
    sectionTitle: chunk.sectionTitle || '',
    content: chunk.content || '',
  });
  chunkModalOpen.value = true;
}

async function submitChunkModal() {
  if (!chunkForm.content.trim()) {
    message.warning('请填写正文或答案内容');
    return;
  }
  if (chunkForm.chunkType === 'qa' && !chunkForm.question.trim()) {
    message.warning('QA 模式必须填写标准问题');
    return;
  }
  savingChunk.value = true;
  try {
    if (editingChunk.value) {
      await openworkAdminApi.updateKbChunk(selectedOrgId.value, activeKb.value.id, editingChunk.value.id, {
        question: chunkForm.question,
        sectionTitle: chunkForm.sectionTitle,
        content: chunkForm.content,
      });
      message.success('分块已更新');
    } else {
      await openworkAdminApi.addManualKbChunk(selectedOrgId.value, activeKb.value.id, activeDoc.value.id, {
        ...chunkForm,
      });
      message.success('已补录新分块');
    }
    chunkModalOpen.value = false;
    await Promise.all([loadChunks(), refreshActiveKb()]);
  } catch (e: any) {
    message.error(e?.message || '保存分块失败');
  } finally {
    savingChunk.value = false;
  }
}

async function toggleChunkEnabled(chunk: any, enabled: boolean) {
  try {
    await openworkAdminApi.updateKbChunk(selectedOrgId.value, activeKb.value.id, chunk.id, { enabled });
    chunk.enabled = enabled;
    await refreshActiveKb();
  } catch (e: any) {
    message.error(e?.message || '更新分块状态失败');
  }
}

async function handleDeleteChunk(chunk: any) {
  try {
    await openworkAdminApi.deleteKbChunk(selectedOrgId.value, activeKb.value.id, chunk.id);
    message.success('已删除分块');
    await Promise.all([loadChunks(), refreshActiveKb()]);
  } catch (e: any) {
    message.error(e?.message || '删除分块失败');
  }
}

// ---------- 召回测试 ----------
/** 换库后保留当前页签，清空上一库的条件。 */
function switchTestLibrary(id: string) {
  const kb = kbList.value.find(item => item.id === id);
  if (kb) enterKb(kb, 'hit-test');
}

/** 条件一变即使旧请求尚未完成，也不能继续展示旧结果。 */
function clearTest() {
  hitRequest?.abort();
  hitRequest = undefined;
  hitData.value = null;
  hitSource.value = null;
  hitError.value = '';
  runningHitTest.value = false;
}
watch([selectedOrgId, activeTab, activeKb, refreshKey, hitQuery, hitMode, hitTopK], clearTest, { flush: 'sync' });
onBeforeUnmount(clearTest);

/** 只接受本次所选库的结果；超时、请求失败不能伪装为没有命中。 */
async function runHitTest() {
  if (!canTest.value || runningHitTest.value) return;
  clearTest();
  const request = hitRequest = new AbortController();
  const kb = activeKb.value.id;
  runningHitTest.value = true;
  try {
    const { data } = await openworkAdminApi.hitTestKb(selectedOrgId.value, {
      query: hitQuery.value.trim(),
      kbIds: [kb],
      topK: hitTopK.value,
      mode: hitMode.value,
    }, request.signal);
    if (request !== hitRequest) return;
    if (data?.kbId !== kb || !data.operator || !Array.isArray(data.hits) || data.hits.some((h: Hit) => h.kbId !== kb || !h.sourceVersion)) {
      throw new Error();
    }
    hitData.value = data;
  } catch (e: any) {
    if (request === hitRequest) hitError.value = e?.code === 'ECONNABORTED' ? '检索超时，请重试' : '检索失败，请核对权限与资料状态';
  } finally {
    if (request === hitRequest) runningHitTest.value = false;
  }
}

// ---------- 权限与设置 ----------
async function saveKbSettings() {
  if (!activeKb.value || !settingsForm.name.trim()) {
    message.warning('知识库名称不能为空');
    return;
  }
  savingSettings.value = true;
  try {
    const res = await openworkAdminApi.updateKb(selectedOrgId.value, activeKb.value.id, {
      ...settingsForm, expectedRevision: activeKb.value.revision,
    });
    applySavedKb(res.data);
    message.success('设置已保存');
  } catch (e: any) {
    message.error(e?.message || '保存失败');
  } finally {
    savingSettings.value = false;
  }
}

async function handleReindexKb() {
  if (!activeKb.value) return;
  reindexing.value = true;
  try {
    const res = await openworkAdminApi.reindexKb(selectedOrgId.value, activeKb.value.id);
    const d = res.data || {};
    message.success(`重建完成：共 ${d.totalChunks ?? 0} 块，成功向量化 ${d.vectorizedChunks ?? 0} 块`);
    await refreshActiveKb();
  } catch (e: any) {
    message.error(e?.message || '重建向量失败');
  } finally {
    reindexing.value = false;
  }
}

function formatBytes(size?: number) {
  if (!size) return '0 B';
  if (size < 1024) return `${size} B`;
  if (size < 1024 * 1024) return `${(size / 1024).toFixed(1)} KB`;
  return `${(size / 1024 / 1024).toFixed(2)} MB`;
}

function formatRetrievalMode(mode: string) {
  const map: Record<string, string> = {
    hybrid_rerank: '混合检索 + Rerank 精排',
    hybrid: '向量 + 关键词 RRF 混合检索',
    keyword_only: '关键词检索',
    keyword_rerank: '关键词检索 + 重排',
    vector: '语义向量',
    keyword_graph: '关键词检索 + 图谱',
    hybrid_graph: '混合检索 + 图谱',
    empty: '无命中',
  };
  return map[mode] || mode;
}

onMounted(initPage);
</script>

<style scoped lang="less">
.kb-page {
  padding: 4px 0 24px;
  min-width: 0;
  .kb-card.readonly { cursor: default; }
}
.upload-target { margin-bottom: 14px; overflow-wrap: anywhere; }
:deep(.ant-alert-message) { overflow-wrap: anywhere; }
@media (max-width: 600px) {
  .kb-page :deep(.ant-tabs-tab + .ant-tabs-tab) { margin-left: 16px; }
  .kb-page .workspace-head { gap: 8px; }
  .kb-page .ws-title { font-size: 16px; }
  .wizard-body .mode-cards { grid-template-columns: 1fr; }
  .chunk-head, .chunk-head :deep(.ant-space) { flex-wrap: wrap; }
}

.page-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 16px;
  margin-bottom: 16px;
  flex-wrap: wrap;
}

.page-title {
  margin: 0;
  font-size: 20px;
  font-weight: 600;
  color: var(--hw-text-primary, #111827);
}

.page-desc {
  margin: 4px 0 0;
  font-size: 13px;
  color: var(--hw-text-secondary, #6b7280);
}

.filter-strip {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 16px;
  gap: 12px;
  flex-wrap: wrap;
}

.muted-text {
  font-size: 12px;
  color: var(--hw-text-secondary, #6b7280);
}

.kb-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(min(310px, 100%), 1fr));
  gap: 16px;
}

.kb-card {
  background: var(--hw-surface, #ffffff);
  border: 1px solid var(--hw-border, #e5e7eb);
  border-radius: 8px;
  padding: 18px;
  cursor: pointer;
  transition: border-color 0.18s ease, box-shadow 0.18s ease, transform 0.18s ease;
  display: flex;
  flex-direction: column;
  min-height: 186px;

  &:hover {
    border-color: var(--hw-primary, #2563eb);
    box-shadow: 0 8px 24px rgba(15, 23, 42, 0.06);
    transform: translateY(-1px);
  }
}

.kb-create-card {
  border-style: dashed;
  align-items: center;
  justify-content: center;
  text-align: center;
  background: transparent;

  .create-plus {
    width: 40px;
    height: 40px;
    border-radius: 10px;
    background: rgba(37, 99, 235, 0.08);
    color: var(--hw-primary, #2563eb);
    font-size: 24px;
    line-height: 40px;
    margin-bottom: 10px;
  }

  .create-title {
    font-size: 15px;
    font-weight: 600;
    color: var(--hw-text-primary, #111827);
  }

  .create-sub {
    margin-top: 6px;
    font-size: 12px;
    color: var(--hw-text-secondary, #6b7280);
    max-width: 240px;
  }
}

.kb-card-top {
  display: flex;
  align-items: flex-start;
  gap: 12px;
}

.kb-icon-box {
  width: 38px;
  height: 38px;
  border-radius: 9px;
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  font-weight: 600;
  font-size: 16px;

  &.public {
    background: rgba(37, 99, 235, 0.1);
    color: #2563eb;
  }

  &.restricted {
    background: rgba(234, 88, 12, 0.1);
    color: #ea580c;
  }
}

.kb-title-wrap {
  flex: 1;
  min-width: 0;
}

.kb-name {
  font-size: 15px;
  font-weight: 600;
  color: var(--hw-text-primary, #111827);
  display: block;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.kb-code {
  font-size: 11px;
  color: var(--hw-text-secondary, #9ca3af);
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
}

.vis-tag {
  margin-right: 0;
}

.kb-desc-text {
  margin-top: 12px;
  font-size: 13px;
  color: var(--hw-text-secondary, #4b5563);
  line-height: 1.5;
  flex: 1;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.kb-meta-row {
  margin-top: 12px;
  font-size: 12px;
  color: var(--hw-text-secondary, #6b7280);
  display: flex;
  align-items: center;
  gap: 6px;
}

.dot-sep {
  opacity: 0.5;
}

.kb-card-foot {
  margin-top: 12px;
  padding-top: 10px;
  border-top: 1px solid var(--hw-border, #f3f4f6);
  display: flex;
  justify-content: space-between;
  align-items: center;
}

/* 第二层工作台 */
.workspace-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 16px;
  margin-bottom: 14px;
  flex-wrap: wrap;
}

.ws-left {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  min-width: 0;
  overflow-wrap: anywhere;
}

.back-btn {
  padding-left: 0;
  font-weight: 500;
}

.ws-title-row {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.ws-title {
  margin: 0;
  font-size: 18px;
  font-weight: 600;
}

.ws-code {
  font-size: 12px;
  color: #6b7280;
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
}

.ws-sub {
  margin-top: 2px;
  font-size: 12px;
  color: #6b7280;
}

/* 召回测试 */
.hit-test-layout {
  overflow-wrap: anywhere;
  h3 { font-size: 16px; font-weight: 600; margin: 20px 0 8px; }
}
.hit-library { width: min(230px, 100%); }
.hit-params {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
}
.hit-search, .hit-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  gap: 8px;
  margin: 12px 0;
}
.hit-row {
  text-align: left;
  width: 100%;
  background: transparent;
  border: 0;
  border-bottom: 1px solid var(--hw-border, #e5e7eb);
  padding: 12px 6px;
  margin: 0;
  color: inherit;
  cursor: pointer;
  .hit-content, small { grid-column: 1/-1; }
  &:enabled:hover, &:focus-visible { background: var(--hw-bg, #f6f7f9); }
  &:disabled { cursor: default; }
}

.rank-badge {
  display: inline-block;
  padding: 1px 7px;
  border-radius: 999px;
  background: #111827;
  color: #ffffff;
  font-size: 11px;
  font-weight: 600;
}

.hit-file {
  font-weight: 600;
}

.qa-question {
  font-weight: 600;
  color: #4f46e5;
  margin-bottom: 4px;
  font-size: 13px;
}

.hit-content {
  font-size: 13px;
  line-height: 1.65;
  white-space: pre-wrap;
  color: var(--hw-text-primary, #1f2937);
}

/* 设置页 */
.settings-form {
  max-width: 920px;
}

.setting-section {
  padding: 16px 0;
  border-bottom: 1px solid var(--hw-border, #f3f4f6);
}

.section-title {
  font-size: 14px;
  font-weight: 600;
  margin-bottom: 12px;
}

.reindex-col {
  display: flex;
  align-items: flex-end;
  padding-bottom: 24px;
}

.mcp-switch-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 16px;
}

.mcp-title {
  font-weight: 500;
}

.mcp-sub {
  font-size: 12px;
  color: #6b7280;
  margin-top: 2px;
}

.setting-actions {
  margin-top: 18px;
}

/* 3 步向导 */
.upload-title {
  font-size: 15px;
  font-weight: 600;
  margin-bottom: 4px;
}

.upload-sub {
  font-size: 12px;
  color: #6b7280;
}

.mode-cards {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px;
  margin-top: 16px;
}

.mode-card {
  border: 1px solid var(--hw-border, #e5e7eb);
  border-radius: 10px;
  padding: 12px 14px;
  cursor: pointer;

  &.active {
    border-color: #2563eb;
    background: rgba(37, 99, 235, 0.04);
  }
}

.mode-title {
  font-weight: 600;
  font-size: 13px;
}

.mode-desc {
  font-size: 12px;
  color: #6b7280;
  margin-top: 4px;
}

.preview-controls {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 12px;
  flex-wrap: wrap;
  gap: 8px;
}

.preview-list {
  max-height: 360px;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.preview-item {
  border: 1px solid var(--hw-border, #e5e7eb);
  border-radius: 8px;
  padding: 10px 12px;
}

.preview-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 6px;
}

.preview-sec {
  font-size: 12px;
  font-weight: 600;
}

.preview-content {
  font-size: 12px;
  line-height: 1.6;
  white-space: pre-wrap;
  color: #374151;
}

.wizard-foot {
  margin-top: 20px;
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: 10px;
}

/* 分块抽屉 */
.chunk-list {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.chunk-item {
  border: 1px solid var(--hw-border, #e5e7eb);
  border-radius: 10px;
  padding: 12px;

  &.disabled {
    opacity: 0.55;
  }
}

.chunk-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 8px;
  gap: 8px;
  flex-wrap: wrap;
}

.chunk-body {
  font-size: 13px;
  line-height: 1.6;
  white-space: pre-wrap;
}

.mb-16 {
  margin-bottom: 16px;
}

.mb-20 {
  margin-bottom: 20px;
}

.picked-files-box {
  margin-top: 10px;
  border: 1px solid var(--hw-border, #e5e7eb);
  border-radius: 8px;
  padding: 6px 10px;
  max-height: 140px;
  overflow-y: auto;
}

.picked-file-row {
  display: flex;
  overflow-wrap: anywhere;
  justify-content: space-between;
  align-items: center;
  font-size: 12px;
  padding: 2px 0;
}

.file-error {
  display: block;
  color: #b42318;
}

.mt-12 {
  margin-top: 12px;
}
</style>
