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
          <p class="page-desc">按部门和角色隔离管理制度、产品手册与技术文档，员工在桌面端提问时自动按权限检索并附带原文出处</p>
        </div>
        <a-space>
          <a-select v-model:value="selectedOrgId" style="width: 240px" placeholder="选择组织" @change="onOrgChange">
            <a-select-option v-for="org in orgList" :key="org.id" :value="org.id">
              {{ org.name }} ({{ org.slug }})
            </a-select-option>
          </a-select>
          <a-button :loading="loadingKbs" @click="loadKbs">刷新</a-button>
          <a-button type="primary" :disabled="!selectedOrgId" @click="openCreateModal">新建知识库</a-button>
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
          <div class="kb-card kb-create-card" @click="openCreateModal">
            <div class="create-plus">+</div>
            <div class="create-title">创建企业知识库</div>
            <div class="create-sub">支持 PDF / Word / Markdown / TXT，上传前可实时预览分段效果</div>
          </div>

          <!-- 知识库卡片 -->
          <div v-for="kb in kbList" :key="kb.id" class="kb-card" @click="enterKb(kb)">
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
              {{ kb.description || '暂无说明，点击进入上传文档或配置权限' }}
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
                <a-tag v-if="kb.mcpEnabled" color="success" size="small">客户端 MCP 已开启</a-tag>
                <a-tag v-else color="default" size="small">MCP 已关闭</a-tag>
              </div>
              <a-popconfirm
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
          <a-button type="text" class="back-btn" @click="leaveKb">← 返回列表</a-button>
          <a-divider type="vertical" />
          <div>
            <div class="ws-title-row">
              <h2 class="ws-title">{{ activeKb.name }}</h2>
              <span class="ws-code">{{ activeKb.kbNo }}</span>
              <a-tag :color="activeKb.visibility === 'restricted' ? 'orange' : 'blue'">
                {{ activeKb.visibility === 'restricted' ? '指定权限' : '全员可见' }}
              </a-tag>
              <a-tag v-if="activeKb.embeddingModel" color="geekblue">混合检索（{{ activeKb.embeddingModel }}）</a-tag>
              <a-tag v-else color="default">关键词检索</a-tag>
              <a-tag v-if="activeKb.mcpEnabled" color="success">内置 MCP 已开启</a-tag>
            </div>
            <div class="ws-sub">{{ activeKb.description || '统一维护该知识库的文档、分段质量、召回效果与访问范围' }}</div>
          </div>
        </div>
        <a-space>
          <a-button @click="refreshActiveKb">刷新</a-button>
          <a-button v-if="activeTab === 'docs'" type="primary" @click="openUploadWizard">上传文档</a-button>
        </a-space>
      </div>

      <a-card :bordered="false" class="workspace-card">
        <a-tabs v-model:activeKey="activeTab">
          <!-- ==================== Tab 1：文档管理 ==================== -->
          <a-tab-pane key="docs" tab="文档管理">
            <a-alert
              v-if="!activeKb.embeddingModel"
              type="info"
              show-icon
              class="mb-16"
              message="当前知识库未绑定向量模型，系统已自动启用中文关键词检索（不影响文档上传与使用）"
            >
              <template #action>
                <a-button size="small" type="link" @click="activeTab = 'settings'">去设置向量模型</a-button>
              </template>
            </a-alert>

            <div class="toolbar-row">
              <a-space wrap>
                <a-input
                  v-model:value="docKeyword"
                  placeholder="搜索文件名或文档编号"
                  allow-clear
                  style="width: 240px"
                  @pressEnter="loadDocuments"
                />
                <a-select v-model:value="docStatusFilter" style="width: 140px" @change="loadDocuments">
                  <a-select-option value="all">全部状态</a-select-option>
                  <a-select-option value="ready">已就绪</a-select-option>
                  <a-select-option value="indexing">处理中</a-select-option>
                  <a-select-option value="failed">处理失败</a-select-option>
                </a-select>
                <a-button @click="loadDocuments">查询</a-button>
              </a-space>
              <span class="muted-text">共 {{ docList.length }} 份文档</span>
            </div>

            <a-table
              :data-source="docList"
              :columns="docColumns"
              :loading="loadingDocs"
              row-key="id"
              size="middle"
              :pagination="{ pageSize: 12, showSizeChanger: false }"
            >
              <template #bodyCell="{ record, column }">
                <template v-if="column.key === 'fileName'">
                  <div class="doc-name-cell">
                    <span class="ext-badge">{{ (record.fileExt || 'DOC').toUpperCase() }}</span>
                    <div>
                      <div class="doc-title">{{ record.fileName }}</div>
                      <div class="doc-sub">{{ record.docNo }} · {{ formatBytes(record.fileSize) }}</div>
                    </div>
                  </div>
                </template>
                <template v-else-if="column.key === 'processMode'">
                  <a-tag v-if="record.processMode === 'qa'" color="purple">QA 问答对</a-tag>
                  <a-tag v-else color="default">原文分块</a-tag>
                </template>
                <template v-else-if="column.key === 'chunks'">
                  <span>{{ record.chunkCount ?? 0 }} 块</span>
                  <span v-if="record.vectorCount > 0" class="muted-text">（已向量化 {{ record.vectorCount }}）</span>
                </template>
                <template v-else-if="column.key === 'status'">
                  <a-tag v-if="record.status === 'ready'" color="success">已就绪</a-tag>
                  <a-tag v-else-if="record.status === 'failed'" color="error">失败</a-tag>
                  <template v-else>
                    <a-tag color="processing">{{ formatDocStatus(record.status) }}</a-tag>
                    <a-progress
                      v-if="record.totalChunks > 0"
                      :percent="Math.min(99, Math.round(((record.processedChunks || 0) / record.totalChunks) * 100))"
                      size="small"
                      style="width: 110px; margin-top: 4px"
                    />
                  </template>
                  <div v-if="record.errorMessage" class="err-tip">{{ record.errorMessage }}</div>
                </template>
                <template v-else-if="column.key === 'createTime'">
                  <span>{{ formatTime(record.createTime) }}</span>
                </template>
                <template v-else-if="column.key === 'action'">
                  <a-space size="small">
                    <a-button type="link" size="small" @click="openChunkDrawer(record)">查看分块</a-button>
                    <a-button
                      v-if="record.status === 'failed'"
                      type="link"
                      size="small"
                      @click="handleRetryDoc(record)"
                    >
                      重试
                    </a-button>
                    <a-popconfirm
                      title="删除文档将同步移除其全部分块，确认继续？"
                      ok-text="删除"
                      cancel-text="取消"
                      @confirm="handleDeleteDoc(record)"
                    >
                      <a-button type="link" danger size="small">删除</a-button>
                    </a-popconfirm>
                  </a-space>
                </template>
              </template>
            </a-table>
          </a-tab-pane>

          <!-- ==================== Tab 2：召回测试 ==================== -->
          <a-tab-pane key="hit-test" tab="召回测试">
            <div class="hit-test-layout">
              <div class="hit-left">
                <div class="panel-label">输入测试问题</div>
                <a-textarea
                  v-model:value="hitQuery"
                  :rows="5"
                  placeholder="输入员工常问的问题，例如：去北京出差酒店每天最多报销多少钱？"
                />
                <div class="hit-params">
                  <div class="param-item">
                    <span>检索模式</span>
                    <a-select v-model:value="hitMode" style="width: 150px">
                      <a-select-option value="hybrid">混合检索（推荐）</a-select-option>
                      <a-select-option value="keyword">仅关键词检索</a-select-option>
                      <a-select-option value="vector">仅语义向量</a-select-option>
                    </a-select>
                  </div>
                  <div class="param-item">
                    <span>返回条数</span>
                    <a-input-number v-model:value="hitTopK" :min="1" :max="20" style="width: 90px" />
                  </div>
                </div>
                <a-button type="primary" block :loading="runningHitTest" @click="runHitTest">开始召回测试</a-button>
                <p class="hit-tip">说明：结果按最终融合得分排序，可直接检验文档分段与关键词/向量召回是否准确。</p>
              </div>

              <div class="hit-right">
                <div class="hit-right-head">
                  <span class="panel-label">命中结果（{{ hitResults.length }} 条）</span>
                  <a-tag v-if="hitActualMode" color="blue">{{ formatRetrievalMode(hitActualMode) }}</a-tag>
                </div>
                <a-empty v-if="!runningHitTest && hitResults.length === 0" description="在左侧输入问题并点击测试，这里将展示命中的原文片段与各路得分" />
                <div v-else class="hit-list">
                  <div v-for="item in hitResults" :key="item.chunkId" class="hit-card">
                    <div class="hit-card-head">
                      <div class="hit-source">
                        <span class="rank-badge">#{{ item.rank }}</span>
                        <span class="hit-file">{{ item.fileName }}</span>
                        <span v-if="item.pageNumber" class="muted-text">· 第 {{ item.pageNumber }} 页</span>
                        <span v-if="item.sectionTitle" class="muted-text">· {{ item.sectionTitle }}</span>
                      </div>
                      <a-space size="small" wrap>
                        <a-tag v-if="item.vectorScore > 0" color="geekblue">向量 {{ item.vectorScore }}</a-tag>
                        <a-tag v-if="item.keywordScore > 0" color="cyan">关键词 {{ item.keywordScore }}</a-tag>
                        <a-tag color="purple">融合 {{ item.finalScore }}</a-tag>
                      </a-space>
                    </div>
                    <div v-if="item.chunkType === 'qa' && item.question" class="qa-question">
                      问：{{ item.question }}
                    </div>
                    <div class="hit-content">{{ item.content }}</div>
                  </div>
                </div>
              </div>
            </div>
          </a-tab-pane>

          <!-- ==================== Tab 3：权限与设置 ==================== -->
          <a-tab-pane key="settings" tab="权限与设置">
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

              <div class="setting-section">
                <div class="section-title">访问权限控制</div>
                <a-form-item label="可见范围">
                  <a-radio-group v-model:value="settingsForm.visibility">
                    <a-radio value="all_members">全员可见（组织内所有成员均可检索）</a-radio>
                    <a-radio value="restricted">仅指定角色或成员可见（组织管理员始终可管理）</a-radio>
                  </a-radio-group>
                </a-form-item>
                <a-row v-if="settingsForm.visibility === 'restricted'" :gutter="16">
                  <a-col :xs="24" :md="12">
                    <a-form-item label="授权角色">
                      <a-select v-model:value="settingsForm.roles" mode="multiple" placeholder="选择可访问的角色">
                        <a-select-option value="owner">组织所有者 (owner)</a-select-option>
                        <a-select-option value="admin">管理员 (admin)</a-select-option>
                        <a-select-option value="member">普通成员 (member)</a-select-option>
                      </a-select>
                    </a-form-item>
                  </a-col>
                  <a-col :xs="24" :md="12">
                    <a-form-item label="授权指定成员">
                      <a-select
                        v-model:value="settingsForm.memberIds"
                        mode="multiple"
                        show-search
                        option-filter-prop="label"
                        placeholder="选择可访问的组织成员"
                        :options="memberSelectOptions"
                      />
                    </a-form-item>
                  </a-col>
                </a-row>
              </div>

              <div class="setting-section">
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
                    <div class="mcp-sub">开启后员工在 OpenWork 客户端无需填写地址或 Token，对话时自动按权限召回（端点：<code>POST /v1/kb/mcp</code>）</div>
                  </div>
                  <a-switch v-model:checked="settingsForm.mcpEnabled" />
                </div>
              </div>

              <div class="setting-actions">
                <a-button type="primary" :loading="savingSettings" @click="saveKbSettings">保存设置</a-button>
              </div>
            </a-form>
          </a-tab-pane>
        </a-tabs>
      </a-card>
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
        <a-form-item label="可见范围">
          <a-radio-group v-model:value="createForm.visibility">
            <a-radio value="all_members">全员可见</a-radio>
            <a-radio value="restricted">指定角色 / 成员可见</a-radio>
          </a-radio-group>
        </a-form-item>
        <a-row v-if="createForm.visibility === 'restricted'" :gutter="12">
          <a-col :span="12">
            <a-form-item label="授权角色">
              <a-select v-model:value="createForm.roles" mode="multiple" placeholder="选择角色">
                <a-select-option value="owner">owner</a-select-option>
                <a-select-option value="admin">admin</a-select-option>
                <a-select-option value="member">member</a-select-option>
              </a-select>
            </a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item label="授权成员">
              <a-select
                v-model:value="createForm.memberIds"
                mode="multiple"
                show-search
                option-filter-prop="label"
                placeholder="选择成员"
                :options="memberSelectOptions"
              />
            </a-form-item>
          </a-col>
        </a-row>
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
      title="上传文档到知识库"
      width="760px"
      :footer="null"
      :mask-closable="false"
    >
      <a-steps :current="uploadStep" size="small" class="mb-20">
        <a-step title="选择文件与模式" />
        <a-step title="分段调参与预览" />
        <a-step title="确认入库" />
      </a-steps>

      <!-- Step 1 -->
      <div v-if="uploadStep === 0" class="wizard-body">
        <a-upload-dragger
          :before-upload="handlePickFile"
          :show-upload-list="false"
          :multiple="true"
          accept=".md,.txt,.pdf,.docx,.xlsx,.csv,.pptx"
        >
          <p class="upload-title">
            {{ uploadForm.files.length > 0 ? `已选择 ${uploadForm.files.length} 个文件（点击可继续追加）` : '点击或将文件拖拽到这里（支持单文件或批量多选）' }}
          </p>
          <p class="upload-sub">
            支持 .pdf、.docx、.xlsx、.csv、.pptx、.md、.txt，单文件 ≤ 20 MB，单批最多 10 个
          </p>
        </a-upload-dragger>

        <div v-if="uploadForm.files.length > 0" class="picked-files-box">
          <div v-for="(f, idx) in uploadForm.files" :key="`${f.name}-${idx}`" class="picked-file-row">
            <span>{{ f.name }} <span class="muted-text">({{ formatBytes(f.size) }})</span></span>
            <a-button type="link" size="small" danger @click="removePickedFile(idx)">移除</a-button>
          </div>
        </div>

        <div class="mode-cards">
          <div
            class="mode-card"
            :class="{ active: uploadForm.processMode === 'direct' }"
            @click="uploadForm.processMode = 'direct'"
          >
            <div class="mode-title">原文直接分块（推荐）</div>
            <div class="mode-desc">保留标题、页码与 Excel/Word 表格表头，速度快、零额外 Token 消耗</div>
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

        <a-checkbox v-model:checked="uploadForm.overwrite" class="mt-12">
          如知识库已有相同内容文档，允许直接覆盖更新
        </a-checkbox>

        <div class="wizard-foot">
          <a-button @click="uploadWizardOpen = false">取消</a-button>
          <a-button
            v-if="uploadForm.files.length === 1"
            :loading="previewLoading"
            @click="goToPreviewStep"
          >
            预览分段效果
          </a-button>
          <a-button
            type="primary"
            :disabled="uploadForm.files.length === 0"
            :loading="uploadingDoc"
            @click="submitUploadDoc"
          >
            {{ uploadForm.files.length > 1 ? `批量异步入库（${uploadForm.files.length} 个文件）` : '直接异步入库' }}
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
          <a-descriptions-item label="重复文档策略">{{ uploadForm.overwrite ? '允许覆盖' : '拦截重复' }}</a-descriptions-item>
        </a-descriptions>

        <div class="wizard-foot">
          <a-button @click="uploadStep = 1">返回调参</a-button>
          <a-button type="primary" :loading="uploadingDoc" @click="submitUploadDoc">确认并入库</a-button>
        </div>
      </div>
    </a-modal>

    <!-- ==================== 分块查看、微调与手工补录 QA 抽屉 ==================== -->
    <a-drawer
      v-model:open="chunkDrawerOpen"
      :title="`分块管理 · ${activeDoc?.fileName || ''}`"
      width="680px"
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
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue';
import { message } from 'ant-design-vue';
import { openworkAdminApi } from '/@/api/business/openwork/openwork-admin-api';

const orgList = ref<any[]>([]);
const selectedOrgId = ref<string>('');
const memberList = ref<any[]>([]);
const providerList = ref<any[]>([]);

// 第一层：卡片广场状态
const loadingKbs = ref(false);
const kbList = ref<any[]>([]);
const kbKeyword = ref('');
const visibilityFilter = ref('all');

// 第二层：单库工作台状态
const activeKb = ref<any | null>(null);
const activeTab = ref('docs');

// 文档列表
const loadingDocs = ref(false);
const docList = ref<any[]>([]);
const docKeyword = ref('');
const docStatusFilter = ref('all');

const docColumns = [
  { title: '文档名称', key: 'fileName', width: 320 },
  { title: '处理模式', key: 'processMode', width: 120 },
  { title: '分块统计', key: 'chunks', width: 160 },
  { title: '状态', key: 'status', width: 130 },
  { title: '上传时间', key: 'createTime', width: 160 },
  { title: '操作', key: 'action', width: 170 },
];

// 新建知识库弹窗
const createModalOpen = ref(false);
const creatingKb = ref(false);
const createForm = reactive({
  name: '',
  description: '',
  visibility: 'all_members',
  roles: [] as string[],
  memberIds: [] as string[],
  chunkSize: 500,
  chunkOverlap: 80,
});

// 3 步上传与分块预览
const uploadWizardOpen = ref(false);
const uploadStep = ref(0);
const previewLoading = ref(false);
const uploadingDoc = ref(false);
const uploadForm = reactive<{
  file: File | null;
  files: File[];
  processMode: 'direct' | 'qa';
  chunkSize: number;
  chunkOverlap: number;
  separator: string;
  overwrite: boolean;
}>({
  file: null,
  files: [],
  processMode: 'direct',
  chunkSize: 500,
  chunkOverlap: 80,
  separator: '',
  overwrite: false,
});
let docPollTimer: ReturnType<typeof setInterval> | null = null;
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
const hitActualMode = ref('');
const hitResults = ref<any[]>([]);

// 权限与设置表单
const savingSettings = ref(false);
const reindexing = ref(false);
const settingsForm = reactive({
  name: '',
  description: '',
  visibility: 'all_members',
  roles: [] as string[],
  memberIds: [] as string[],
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

const memberSelectOptions = computed(() =>
  memberList.value.map((m) => ({
    label: `${m.name || m.email} (${m.email})`,
    value: m.userId || m.id,
  }))
);

async function initPage() {
  try {
    const res = await openworkAdminApi.listOrgs();
    orgList.value = res.data || [];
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
  activeKb.value = null;
  await Promise.all([loadKbs(), loadOrgMeta()]);
}

async function loadOrgMeta() {
  if (!selectedOrgId.value) return;
  try {
    const [mRes, pRes] = await Promise.all([
      openworkAdminApi.listMembers(selectedOrgId.value),
      openworkAdminApi.listProviders(selectedOrgId.value),
    ]);
    memberList.value = mRes.data || [];
    providerList.value = pRes.data || [];
  } catch {
    // 非核心元信息加载失败不阻断页面
  }
}

async function loadKbs() {
  if (!selectedOrgId.value) return;
  loadingKbs.value = true;
  try {
    const res = await openworkAdminApi.listKbs(selectedOrgId.value, {
      keyword: kbKeyword.value || undefined,
      visibility: visibilityFilter.value,
    });
    kbList.value = res.data || [];
  } catch (e: any) {
    message.error(e?.message || '加载知识库列表失败');
  } finally {
    loadingKbs.value = false;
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
    visibility: 'all_members',
    roles: [],
    memberIds: [],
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
    await openworkAdminApi.deleteKb(selectedOrgId.value, kb.id);
    message.success('已删除知识库');
    await loadKbs();
  } catch (e: any) {
    message.error(e?.message || '删除失败');
  }
}

function enterKb(kb: any) {
  activeKb.value = kb;
  activeTab.value = 'docs';
  hitResults.value = [];
  hitActualMode.value = '';
  syncSettingsForm(kb);
  loadDocuments();
}

function leaveKb() {
  activeKb.value = null;
  loadKbs();
}

function syncSettingsForm(kb: any) {
  Object.assign(settingsForm, {
    name: kb.name || '',
    description: kb.description || '',
    visibility: kb.visibility || 'all_members',
    roles: Array.isArray(kb.roles) ? [...kb.roles] : [],
    memberIds: Array.isArray(kb.memberIds) ? [...kb.memberIds] : [],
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

async function refreshActiveKb() {
  await loadKbs();
  if (activeKb.value) {
    const latest = kbList.value.find((k) => k.id === activeKb.value.id);
    if (latest) {
      activeKb.value = latest;
      syncSettingsForm(latest);
    }
    await loadDocuments();
  }
}

async function loadDocuments(silent = false) {
  if (!selectedOrgId.value || !activeKb.value) return;
  if (!silent) loadingDocs.value = true;
  try {
    const res = await openworkAdminApi.listKbDocuments(selectedOrgId.value, activeKb.value.id, {
      keyword: docKeyword.value || undefined,
      status: docStatusFilter.value,
    });
    docList.value = res.data || [];
    syncDocPolling();
  } catch (e: any) {
    if (!silent) message.error(e?.message || '加载文档列表失败');
  } finally {
    if (!silent) loadingDocs.value = false;
  }
}

function syncDocPolling() {
  const hasRunning = docList.value.some((d) => ['queued', 'parsing', 'indexing'].includes(d.status));
  if (hasRunning && !docPollTimer) {
    docPollTimer = setInterval(() => {
      if (activeKb.value) {
        loadDocuments(true);
      } else {
        stopDocPolling();
      }
    }, 3000);
  } else if (!hasRunning) {
    stopDocPolling();
  }
}

function stopDocPolling() {
  if (docPollTimer) {
    clearInterval(docPollTimer);
    docPollTimer = null;
  }
}

// ---------- 单/批量上传与预览 ----------
function openUploadWizard() {
  uploadStep.value = 0;
  uploadForm.file = null;
  uploadForm.files = [];
  uploadForm.processMode = 'direct';
  uploadForm.chunkSize = activeKb.value?.chunkSize || 500;
  uploadForm.chunkOverlap = activeKb.value?.chunkOverlap ?? 80;
  uploadForm.separator = activeKb.value?.chunkSeparator || '';
  uploadForm.overwrite = false;
  previewData.totalChunks = 0;
  previewData.previewCount = 0;
  previewData.chunks = [];
  uploadWizardOpen.value = true;
}

function handlePickFile(file: File) {
  if (uploadForm.files.length >= 10) {
    message.warning('单次最多批量选择 10 个文件');
    return false;
  }
  uploadForm.files = [...uploadForm.files, file];
  uploadForm.file = uploadForm.files[0] || null;
  return false;
}

function removePickedFile(index: number) {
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

async function submitUploadDoc() {
  if (uploadForm.files.length === 0 || !activeKb.value) return;
  uploadingDoc.value = true;
  try {
    const fd = new FormData();
    fd.append('processMode', uploadForm.processMode);
    fd.append('chunkSize', String(uploadForm.chunkSize));
    fd.append('chunkOverlap', String(uploadForm.chunkOverlap));
    if (uploadForm.separator) {
      fd.append('separator', uploadForm.separator);
    }
    fd.append('overwrite', String(uploadForm.overwrite));
    if (uploadForm.files.length === 1) {
      fd.append('file', uploadForm.files[0]);
      await openworkAdminApi.uploadKbDocumentAsync(selectedOrgId.value, activeKb.value.id, fd);
      message.success('文档已提交至后台异步解析');
    } else {
      uploadForm.files.forEach((f) => fd.append('files', f));
      const res = await openworkAdminApi.uploadKbDocumentsBatch(selectedOrgId.value, activeKb.value.id, fd);
      const d = res.data || {};
      message.success(`批量提交完成：${d.acceptedCount ?? 0} 个已入队${d.skippedCount ? `，${d.skippedCount} 个跳过` : ''}`);
    }
    uploadWizardOpen.value = false;
    await refreshActiveKb();
  } catch (e: any) {
    message.error(e?.message || '上传入库失败');
  } finally {
    uploadingDoc.value = false;
  }
}

async function handleRetryDoc(doc: any) {
  try {
    await openworkAdminApi.retryKbDocument(selectedOrgId.value, activeKb.value.id, doc.id);
    message.success('重试解析完成');
    await refreshActiveKb();
  } catch (e: any) {
    message.error(e?.message || '重试失败');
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
  loadingChunks.value = true;
  try {
    const res = await openworkAdminApi.listKbChunks(selectedOrgId.value, activeKb.value.id, activeDoc.value.id);
    chunkList.value = res.data || [];
  } catch (e: any) {
    message.error(e?.message || '加载分块失败');
  } finally {
    loadingChunks.value = false;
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
    await Promise.all([loadChunks(), loadDocuments()]);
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
  } catch (e: any) {
    message.error(e?.message || '更新分块状态失败');
  }
}

async function handleDeleteChunk(chunk: any) {
  try {
    await openworkAdminApi.deleteKbChunk(selectedOrgId.value, activeKb.value.id, chunk.id);
    message.success('已删除分块');
    await Promise.all([loadChunks(), loadDocuments()]);
  } catch (e: any) {
    message.error(e?.message || '删除分块失败');
  }
}

// ---------- 召回测试 ----------
async function runHitTest() {
  if (!hitQuery.value.trim() || !activeKb.value) {
    message.warning('请输入测试问题');
    return;
  }
  runningHitTest.value = true;
  try {
    const res = await openworkAdminApi.hitTestKb(selectedOrgId.value, {
      query: hitQuery.value.trim(),
      kbIds: [activeKb.value.id],
      topK: hitTopK.value,
      mode: hitMode.value,
    });
    const data = res.data || {};
    hitActualMode.value = data.retrievalMode || '';
    hitResults.value = data.hits || [];
  } catch (e: any) {
    message.error(e?.message || '召回测试失败');
  } finally {
    runningHitTest.value = false;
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
    const res = await openworkAdminApi.updateKb(selectedOrgId.value, activeKb.value.id, { ...settingsForm });
    activeKb.value = res.data;
    syncSettingsForm(res.data);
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

function formatTime(iso?: string) {
  if (!iso) return '-';
  return iso.replace('T', ' ').slice(0, 16);
}

function formatRetrievalMode(mode: string) {
  const map: Record<string, string> = {
    hybrid_rerank: '混合检索 + Rerank 精排',
    hybrid: '向量 + 关键词 RRF 混合检索',
    keyword_only: '关键词检索（未启用向量）',
    empty: '无命中',
  };
  return map[mode] || mode;
}

function formatDocStatus(status?: string) {
  const map: Record<string, string> = {
    queued: '排队中',
    parsing: '解析中',
    indexing: '入库中',
    ready: '已就绪',
    failed: '失败',
  };
  return map[status || ''] || status || '-';
}

onMounted(initPage);
onBeforeUnmount(stopDocPolling);
</script>

<style scoped lang="less">
.kb-page {
  padding: 4px 0 24px;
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
  grid-template-columns: repeat(auto-fill, minmax(310px, 1fr));
  gap: 16px;
}

.kb-card {
  background: var(--hw-surface, #ffffff);
  border: 1px solid var(--hw-border, #e5e7eb);
  border-radius: 12px;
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

.workspace-card {
  border-radius: 12px;
}

.toolbar-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 14px;
  flex-wrap: wrap;
  gap: 10px;
}

.doc-name-cell {
  display: flex;
  align-items: center;
  gap: 10px;
}

.ext-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 36px;
  height: 26px;
  border-radius: 6px;
  background: rgba(37, 99, 235, 0.08);
  color: #2563eb;
  font-size: 11px;
  font-weight: 600;
  flex-shrink: 0;
}

.doc-title {
  font-weight: 500;
  color: var(--hw-text-primary, #111827);
}

.doc-sub {
  font-size: 12px;
  color: #6b7280;
}

.err-tip {
  font-size: 11px;
  color: #dc2626;
  margin-top: 2px;
}

/* 召回测试 */
.hit-test-layout {
  display: grid;
  grid-template-columns: 340px 1fr;
  gap: 20px;

  @media (max-width: 960px) {
    grid-template-columns: 1fr;
  }
}

.hit-left {
  background: rgba(15, 23, 42, 0.02);
  border: 1px solid var(--hw-border, #e5e7eb);
  border-radius: 10px;
  padding: 16px;
  align-self: start;
}

.panel-label {
  font-size: 14px;
  font-weight: 600;
  margin-bottom: 10px;
  display: block;
}

.hit-params {
  display: flex;
  justify-content: space-between;
  gap: 10px;
  margin: 12px 0 14px;
}

.param-item {
  display: flex;
  flex-direction: column;
  gap: 4px;
  font-size: 12px;
  color: #6b7280;
}

.hit-tip {
  margin: 10px 0 0;
  font-size: 12px;
  color: #6b7280;
  line-height: 1.5;
}

.hit-right-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 10px;
}

.hit-list {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.hit-card {
  border: 1px solid var(--hw-border, #e5e7eb);
  border-radius: 10px;
  padding: 14px;
  background: var(--hw-surface, #ffffff);
}

.hit-card-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 8px;
}

.hit-source {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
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
  justify-content: space-between;
  align-items: center;
  font-size: 12px;
  padding: 2px 0;
}

.mt-12 {
  margin-top: 12px;
}
</style>
