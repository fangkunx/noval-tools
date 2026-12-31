/**
 * 小说推文漫画工作台 - 前端应用
 * 连接后端 API 实现数据持久化
 */
const API_BASE = '';
const view = document.querySelector('#view');
const modalRoot = document.querySelector('#modal-root');
const toast = document.querySelector('#toast');
const scriptList = document.querySelector('#script-list');

let currentNovelId = null;
let currentView = 'novels';
let storyPage = 1;
let storyPageSize = 10;
let storyTotal = 0;
let storyRenderToken = 0; // 防止并发请求时旧响应覆盖新页面
let storyPollTimer = null; // 批量任务进行中轮询当前页
let assetFilterNovelId = null; // 资产页小说过滤：null = 显示全部
let assetFilterType = 'all'; // 资产页类型过滤
let assetSearchKeyword = ''; // 资产页搜索关键词
let assetSelectMode = false; // 资产页批量选择模式
let selectedAssetKeys = new Set(); // 资产页已勾选资产 key
let assetItemsCache = []; // 资产页当前加载的预设资产
let assetNovelsCache = []; // 资产页当前加载的小说列表
let promptCategoryFilter = '全部'; // 我的提示词分类筛选
let promptEditor = null; // 提示词编辑器的 EasyMDE 实例
let styleEditor = null; // 画风描述编辑器的 EasyMDE 实例
let styleSceneEditor = null; // 场景/道具画风描述编辑器的 EasyMDE 实例
let styleImageUploadPromise = null; // 画风图片上传中的 Promise
let novelSelectMode = false; // 我的小说：选择模式
let selectedNovelIds = new Set(); // 我的小说：已选小说 id
let storyColResizeState = null; // 分镜表格列宽拖拽状态
let storyRowResizeState = null; // 分镜表格行高拖拽状态
let storyResizeJustEnded = false; // 刚结束列宽/行高拖拽，避免误触发行选中切换
let storyMainImageResizeObserver = null; // 主图随单元格尺寸自适应观察器
let selectedStoryShotId = null; // 分镜台当前选中的分镜 id（用于插入分镜）
let storySelectionNovelId = null; // 当前选中分镜所属小说 id
const STORY_COL_WIDTHS_KEY = 'storyboard_column_widths_v1'; // 分镜表格列宽本地缓存
const STORY_ROW_HEIGHTS_KEY = 'storyboard_row_heights_v1'; // 分镜表格行高本地缓存

// ========== API 调用 ==========
async function api(path, options = {}) {
  const isFormData = typeof FormData !== 'undefined' && options.body instanceof FormData;
  const resp = await fetch(API_BASE + path, {
    cache: 'no-store',
    ...options,
    headers: isFormData ? (options.headers || {}) : { 'Content-Type': 'application/json', ...(options.headers || {}) }
  });
  if (!resp.ok) {
    const err = await resp.json().catch(() => ({ error: 'Unknown error' }));
    throw new Error(err.message || err.error || 'Request failed');
  }
  if (resp.status === 204) return null;
  return resp.json();
}

// ========== 小说列表（剧本列表） ==========
async function loadNovelList() {
  try {
    const novels = await api('/api/novels');
    scriptList.innerHTML = novels.map((n, i) =>
      `<div class="script ${i === 0 ? 'active' : ''}" data-novel-id="${n.id}">▤ <span>${n.title || '未命名'}</span><i>id:${n.id}</i><b></b></div>`
    ).join('');
    if (novels.length > 0) {
      currentNovelId = novels[0].id;
    }
  } catch (e) {
    scriptList.innerHTML = '<div class="script">加载失败</div>';
  }
}

// ========== 视图渲染 ==========
function shell(title, sub, actions = '') {
  return `<div class="page-head"><div><h1>${title}</h1><p>${sub}</p></div><div class="head-actions">${actions}</div></div>`;
}

function chips(items, activeIndex = 0) {
  return `<div class="chips">${items.map((x, i) =>
    `<button class="chip ${i === activeIndex ? 'active' : ''}">${x}</button>`
  ).join('')}</div>`;
}

function addCard(label = '创建新内容') {
  return `<div class="card add-card" data-action="add"><strong>＋</strong><span>${label}</span></div>`;
}

async function show(viewName = 'novels') {
  currentView = viewName;
  if (viewName !== 'story') stopStoryPolling();
  if (viewName !== 'novels') {
    novelSelectMode = false;
    selectedNovelIds.clear();
  }
  if (viewName !== 'assets') {
    assetSelectMode = false;
    selectedAssetKeys.clear();
  }
  document.querySelectorAll('.main-nav button').forEach(b =>
    b.classList.toggle('active', b.dataset.view === viewName)
  );

  switch (viewName) {
    case 'novels': await renderNovels(); break;
    case 'assets': await renderAssets(); break;
    case 'styles': await renderStyles(); break;
    case 'prompts': await renderPrompts(); break;
    case 'accounts': await renderAccounts(); break;
    case 'story': await renderStory(); break;
  }
}

// ========== 小说库 ==========
async function renderNovels() {
  let novels = [];
  try { novels = await api('/api/novels'); } catch (e) {}

  view.innerHTML = `
    <div class="novels">
      ${shell('我的小说', '历史导入的小说内容，以卡片形式展示并支持编辑。',
        `<button class="btn ${novelSelectMode ? 'teal' : 'gold'}" data-action="select-novels">${novelSelectMode ? '取消选择' : '选择'}</button>
         <input class="search" placeholder="⌕ 搜索小说名字或者小说内容..." />`)}
      ${chips(['全部', '知乎', '番茄', '老福特', '其他'])}
      ${novelSelectMode ? `
        <div class="novel-select-bar">
          <span>已选 <b id="novel-selected-count">${selectedNovelIds.size}</b> 部小说</span>
          <button class="btn-sm" id="novel-select-all-btn" data-action="novel-select-all">全选</button>
          <button class="btn-sm danger" data-action="delete-selected-novels" id="novel-delete-selected-btn" ${selectedNovelIds.size ? '' : 'disabled'}>删除所选</button>
        </div>` : ''}
      <div class="grid novels-grid ${novelSelectMode ? 'selecting' : ''}">
        ${addCard('创建小说')}
        ${novels.map(n => `
          <div class="card novel-card ${n.vip ? 'vip' : ''} ${selectedNovelIds.has(n.id) ? 'selected' : ''}" data-novel-id="${n.id}" data-action="open-novel">
            <div class="novel-card-head">
              <div class="novel-card-actions">
                <input type="checkbox" class="novel-check" data-action="toggle-novel-select" data-novel-id="${n.id}" ${selectedNovelIds.has(n.id) ? 'checked' : ''} title="选择小说" />
                <button class="btn-sm danger novel-delete-btn" data-action="delete-novel" data-novel-id="${n.id}" title="删除小说">删除</button>
              </div>
              <div class="bookmark">${n.vip ? '♛' : '♡'}</div>
            </div>
            <h3>${n.title || '未命名'}</h3>
            <p class="meta">${n.vip ? 'VIP 持续更新' : (n.source || '')}</p>
            <div class="novel-text">${n.content || '暂无内容'}</div>
          </div>
        `).join('')}
      </div>
    </div>`;
}

function toggleNovelSelection(card, checkbox, checked) {
  const nid = parseInt(checkbox?.dataset.novelId || card?.dataset.novelId);
  if (!nid) return;
  if (checkbox) checkbox.checked = checked;
  if (card) card.classList.toggle('selected', checked);
  if (checked) selectedNovelIds.add(nid); else selectedNovelIds.delete(nid);
  updateNovelSelectBar();
}

function updateNovelSelectBar() {
  const countEl = document.getElementById('novel-selected-count');
  if (countEl) countEl.textContent = selectedNovelIds.size;
  const delBtn = document.getElementById('novel-delete-selected-btn');
  if (delBtn) delBtn.disabled = selectedNovelIds.size === 0;
  const allBtn = document.getElementById('novel-select-all-btn');
  if (allBtn) {
    const checks = Array.from(document.querySelectorAll('.novel-check'));
    const allSelected = checks.length > 0 && checks.every(cb => cb.checked);
    allBtn.textContent = allSelected ? '取消全选' : '全选';
  }
}

// ========== 资产库（数据源：小说预设） ==========
function assetKey(a) {
  return `${a.novelId}|${a.type}|${a.name}`;
}

function assetTypeLabel(type) {
  const t = String(type || '').toUpperCase();
  if (t === 'CHARACTER') return '角色';
  if (t === 'SCENE') return '场景';
  if (t === 'PROP') return '道具';
  return '资产';
}

function getFilteredAssetItems() {
  // 未选择小说时不展示任何资产
  if (assetFilterNovelId == null) return [];
  const kw = assetSearchKeyword.trim().toLowerCase();
  return assetItemsCache.filter(a => {
    if (a.novelId !== assetFilterNovelId) return false;
    if (assetFilterType !== 'all' && String(a.type).toUpperCase() !== assetFilterType) return false;
    if (kw) {
      const name = (a.name || '').toLowerCase();
      const desc = (a.description || '').toLowerCase();
      if (!name.includes(kw) && !desc.includes(kw)) return false;
    }
    return true;
  });
}

function getSelectedAssetItems() {
  return assetItemsCache.filter(a => selectedAssetKeys.has(assetKey(a)));
}

function findAssetItem(novelId, type, name) {
  const nid = parseInt(novelId);
  const t = String(type || '').toUpperCase();
  return assetItemsCache.find(a =>
    a.novelId === nid && String(a.type || '').toUpperCase() === t && a.name === name) || null;
}

function openAssetBatchImageModal() {
  const items = getSelectedAssetItems();
  if (!items.length) { notify('请先勾选要生成形象的资产'); return; }
  const modalItems = items.map(a => ({
    novelId: a.novelId,
    type: String(a.type || 'CHARACTER').toLowerCase(),
    name: a.name,
    description: a.description || '',
    imageUrl: a.imageUrl || '',
    imageUrls: a.imageUrls || []
  }));
  openPresetBatchImageModal(modalItems, { context: 'assets', defaultNovelId: modalItems[0].novelId });
}

async function uploadSelectedAssetsToCloud(button) {
  const items = getSelectedAssetItems();
  if (!items.length) { notify('请先勾选要上传链接的资产'); return; }
  const withImage = items.filter(a => a.imageUrl && a.imageUrl.trim());
  const skipped = items.length - withImage.length;
  if (!withImage.length) { notify('所选资产都没有图片，无法上传云盘'); return; }
  if (button && button.disabled) return;
  const originalLabel = button ? button.textContent : '一键链接';
  if (button) {
    button.disabled = true;
    button.textContent = `上传中 0/${withImage.length}`;
  }
  let success = 0;
  let failed = 0;
  let firstError = '';
  for (let i = 0; i < withImage.length; i++) {
    const item = withImage[i];
    if (button) button.textContent = `上传中 ${i + 1}/${withImage.length}`;
    try {
      await api('/api/preset-assets/upload-cloud', {
        method: 'POST',
        body: JSON.stringify({ novelId: item.novelId, type: item.type, name: item.name })
      });
      success++;
    } catch (e) {
      failed++;
      if (!firstError) firstError = e.message;
    }
  }
  if (button) {
    button.disabled = false;
    button.textContent = originalLabel;
  }
  const parts = [`成功 ${success} 项`];
  if (skipped) parts.push(`跳过无图 ${skipped} 项`);
  if (failed) parts.push(`失败 ${failed} 项${firstError ? `（${firstError}）` : ''}`);
  notify(`一键链接完成：${parts.join('，')}`);
  await renderAssets();
}

function renderAssetCardsHtml() {
  const list = getFilteredAssetItems();
  const cards = list.map(a => {
    const key = assetKey(a);
    const selected = selectedAssetKeys.has(key);
    const urls = Array.isArray(a.imageUrls) ? a.imageUrls.filter(Boolean) : [];
    const mainUrl = a.imageUrl || urls[urls.length - 1] || '';
    const type = String(a.type || '').toUpperCase();
    const typeClass = type === 'CHARACTER' ? 'character' : type === 'SCENE' ? 'scene' : 'prop';
    const icon = type === 'CHARACTER' ? '♙' : type === 'SCENE' ? '▧' : '◉';
    const count = urls.length || (mainUrl ? 1 : 0);
    return `
      <div class="card asset-card ${selected ? 'selected' : ''}" data-action="open-asset-edit"
           data-novel-id="${a.novelId}" data-type="${escapeHtml(type)}" data-name="${escapeHtml(a.name || '')}">
        <input type="checkbox" class="asset-check" data-action="toggle-asset-select"
               data-novel-id="${a.novelId}" data-type="${escapeHtml(type)}" data-name="${escapeHtml(a.name || '')}"
               ${selected ? 'checked' : ''} title="选择资产" />
        <div class="asset-art ${typeClass}">
          ${mainUrl
            ? `<img src="${escapeHtml(mainUrl)}" alt="${escapeHtml(a.name || '')}" loading="lazy" onerror="this.parentNode.classList.add('img-failed');this.remove()" />`
            : `<span class="asset-art-placeholder">${icon}</span>`}
        </div>
        <div class="asset-card-body">
          <div class="asset-card-title-row">
            <strong class="asset-card-title" title="${escapeHtml(a.name || '')}">${escapeHtml(a.name || '未命名')}</strong>
            <span class="asset-type-tag type-${typeClass}">${assetTypeLabel(type)}</span>
          </div>
          <div class="asset-novel-tag" title="${escapeHtml(a.novelTitle || '')}">《${escapeHtml(a.novelTitle || '未命名小说')}》</div>
          <div class="asset-card-desc" title="${escapeHtml(a.description || '')}">${escapeHtml(a.description || '暂无描述')}</div>
          <div class="asset-card-foot">
            <span class="asset-img-count">${count ? `${count} 张图` : '暂无图片'}</span>
            <span class="asset-card-actions">
              <button class="btn-sm" data-action="open-asset-edit" data-novel-id="${a.novelId}"
                      data-type="${escapeHtml(type)}" data-name="${escapeHtml(a.name || '')}">编辑</button>
              <button class="btn-sm danger" data-action="delete-asset" data-novel-id="${a.novelId}"
                      data-type="${escapeHtml(type)}" data-name="${escapeHtml(a.name || '')}">删除</button>
            </span>
          </div>
        </div>
      </div>`;
  }).join('');
  let emptyHint = '';
  if (assetFilterNovelId == null) {
    emptyHint = `<div class="asset-empty-hint">请先选择小说，查看该小说预设中的角色 / 场景 / 道具。</div>`;
  } else if (list.length === 0) {
    emptyHint = `<div class="asset-empty-hint">没有符合条件的资产。可以切换筛选条件，或到「分镜台 → 预设设置」中推理生成角色/场景/道具。</div>`;
  }
  return `${addCard('创建资产')}${cards}${emptyHint}`;
}

function updateAssetSelectBar() {
  const countEl = document.getElementById('asset-selected-count');
  if (countEl) countEl.textContent = selectedAssetKeys.size;
  const delBtn = document.getElementById('asset-delete-selected-btn');
  if (delBtn) {
    delBtn.disabled = selectedAssetKeys.size === 0;
    delBtn.textContent = selectedAssetKeys.size ? `删除(${selectedAssetKeys.size})` : '删除';
  }
  const allBtn = document.getElementById('asset-select-all-btn');
  if (allBtn) {
    const visible = getFilteredAssetItems();
    const allSelected = visible.length > 0 && visible.every(a => selectedAssetKeys.has(assetKey(a)));
    allBtn.textContent = allSelected ? '取消全选' : '全选';
  }
}

function renderAssetGrid() {
  const grid = document.getElementById('assets-grid');
  if (!grid) return;
  grid.classList.toggle('selecting', assetSelectMode);
  grid.innerHTML = renderAssetCardsHtml();
  updateAssetSelectBar();
}

async function renderAssets() {
  let novels = [];
  let assets = [];
  try { novels = await api('/api/novels'); } catch (e) {}
  try { assets = await api('/api/preset-assets'); } catch (e) {
    assets = [];
    notify('加载资产失败: ' + e.message);
  }
  assetNovelsCache = (Array.isArray(novels) ? novels : [])
    .slice()
    .sort((a, b) => Number(b.id) - Number(a.id)); // 按小说 ID 倒序，最新的小说排在最前
  assetItemsCache = Array.isArray(assets) ? assets : [];

  if (assetFilterNovelId != null && !assetNovelsCache.some(n => n.id === assetFilterNovelId)) {
    assetFilterNovelId = null;
  }
  // 默认选择最新（ID 最大）的小说
  if (assetFilterNovelId == null && assetNovelsCache.length) {
    assetFilterNovelId = assetNovelsCache[0].id;
  }
  const validKeys = new Set(assetItemsCache.map(assetKey));
  Array.from(selectedAssetKeys).forEach(k => {
    if (!validKeys.has(k)) selectedAssetKeys.delete(k);
  });

  const novelOptions = [
    `<option value="" ${assetFilterNovelId === null ? 'selected' : ''} disabled>请选择小说</option>`,
    ...assetNovelsCache.map(n =>
      `<option value="${n.id}" ${assetFilterNovelId === n.id ? 'selected' : ''}>${escapeHtml(n.title || `未命名 #${n.id}`)}</option>`)
  ].join('');
  const typeChips = [
    ['all', '全部'],
    ['CHARACTER', '角色'],
    ['SCENE', '场景'],
    ['PROP', '道具']
  ].map(([value, label]) =>
    `<button class="chip ${assetFilterType === value ? 'active' : ''}" data-action="filter-asset-type" data-type="${value}">${label}</button>`
  ).join('');

  view.innerHTML = `
    <div class="assets">
      ${shell('我的资产', '角色 / 场景 / 道具统一来自小说预设，一键形象与链接结果实时写回预设。',
        `<button class="btn ${assetSelectMode ? 'teal' : 'gold'}" data-action="asset-select-mode">${assetSelectMode ? '取消选择' : '选择资产'}</button>
         <button class="btn teal" data-action="asset-batch-image">一键形象</button>
         <button class="btn gold" data-action="asset-upload-cloud">一键链接</button>
         <button class="btn danger" id="asset-delete-selected-btn" data-action="delete-selected-assets" ${selectedAssetKeys.size ? '' : 'disabled'}>${selectedAssetKeys.size ? `删除(${selectedAssetKeys.size})` : '删除'}</button>`)}
      <div class="toolbar asset-toolbar">
        <span class="filter-label">类型：</span>
        ${typeChips}
      </div>
      <div class="asset-filter-row">
        <label class="asset-filter-item">
          <span class="filter-label">小说：</span>
          <select id="asset-novel-select" class="asset-novel-select">${novelOptions}</select>
        </label>
        <input id="asset-search" class="search asset-search" value="${escapeHtml(assetSearchKeyword)}" placeholder="⌕ 搜索资产名称或描述..." />
      </div>
      ${assetSelectMode ? `
        <div class="asset-select-bar">
          <span>已选 <b id="asset-selected-count">${selectedAssetKeys.size}</b> 项资产</span>
          <button class="btn-sm" id="asset-select-all-btn" data-action="asset-select-all">全选</button>
        </div>` : ''}
      <div class="grid asset-grid ${assetSelectMode ? 'selecting' : ''}" id="assets-grid">
        ${renderAssetCardsHtml()}
      </div>
    </div>`;
}

// ========== 画风库 ==========
async function renderStyles() {
  let styles = [];
  try { styles = await api('/api/styles'); } catch (e) {}

  view.innerHTML = `
    <div>
      ${shell('画风库', '生成任务三视图与基础图片的画风提示词模板。',
        `<button class="btn teal" data-action="style-add">＋ 新增画风</button>
         <input class="search" placeholder="⌕ 搜索画风..." />`)}
      <div class="grid">
        ${addCard('新增画风')}
        ${styles.map(s => `
          <div class="card style-card" data-style-id="${s.id}">
            <div class="asset-art">${s.imageUrl ? `<img src="${escapeHtml(s.imageUrl)}" alt="${escapeHtml(s.name || '')}" onerror="this.parentNode.classList.add('img-failed');this.remove()" />` : '✦'}</div>
            <h3 title="${escapeHtml(s.name || '未命名')}">${escapeHtml(s.name || '未命名')}</h3>
            <p class="style-desc-preview" title="${escapeHtml(s.description || '')}">${escapeHtml(s.description || '暂无描述')}</p>
            <div class="tags style-card-actions">
              <span class="tag teal">已使用 ${s.usageCount || 0} 次</span>
              <span class="prompt-card-actions">
                <button class="btn-sm" data-action="edit-style" data-style-id="${s.id}">编辑</button>
                <button class="btn-sm danger" data-action="delete-style" data-style-id="${s.id}">删除</button>
              </span>
            </div>
            <div class="meta">id:${s.id}</div>
          </div>
        `).join('')}
      </div>
    </div>`;
}

// ========== 智能推理模板选择 ==========
async function openSmartTemplateModal(type) {
  await loadPromptCategories();
  const categoryName = type === 'character' ? 'SMART_CHARACTER' 
    : type === 'scene' ? 'SMART_SCENE' 
    : 'SMART_PROP';
  const typeName = type === 'character' ? '角色' : type === 'scene' ? '场景' : '道具';
  
  let templates = [];
  try {
    templates = await api(`/api/prompts?category=${encodeURIComponent(categoryName)}`);
  } catch (e) {
    templates = [];
  }

  if (templates.length === 0) {
    notify(`暂无「${getCategoryLabel(categoryName)}」分类的提示词模板，请先在「我的提示词」中创建`);
    return;
  }

  modalRoot.innerHTML = `
    <div class="modal-back">
      <div class="modal" style="width:min(480px,92vw)">
        <h2>智能${typeName}推理</h2>
        <div class="form-grid">
          <div class="field full"><label>选择推理模板</label>
            <select id="smart-template-select">
              ${templates.map(t => `<option value="${t.id}">${escapeHtml(t.title || `模板 #${t.id}`)}</option>`).join('')}
            </select>
          </div>
        </div>
        <p style="color:#888;font-size:12px;margin:8px 0 0">选择提示词模板后点击「开始推理」，将使用该模板生成${typeName}设定。</p>
        <div class="modal-foot">
          <button class="btn" data-close>取消</button>
          <button class="btn teal" data-action="execute-smart-inference" data-type="${type}">开始推理</button>
        </div>
      </div>
    </div>`;
}

async function executeSmartInference(type, templateId) {
  if (!currentNovelId) { notify('请先选择小说'); return; }
  const typeName = type === 'character' ? '角色' : type === 'scene' ? '场景' : '道具';
  
  // 关闭弹窗
  modalRoot.innerHTML = '';
  notify(`正在智能推理${typeName}...`);

  try {
    // 推理前先保存当前剧情梗概与提示词模板
    await api('/api/presets', {
      method: 'POST',
      body: JSON.stringify(collectPresetPayload())
    });

    const result = await api(`/api/presets/smart?novelId=${currentNovelId}&type=${type}&templateId=${templateId}`, { method: 'POST' });
    const listId = type === 'character' ? 'preset-characters' : type === 'scene' ? 'preset-scenes' : 'preset-props';
    const listEl = document.querySelector(`#${listId}`);
    if (listEl && result.items) {
      listEl.innerHTML = result.items.length > 0
        ? result.items.map(item => renderPresetItem(item, type)).join('')
        : `<div class="sp-empty">暂无${typeName}</div>`;
      refreshAllPresetList();
    }
    notify(`已推理生成 ${result.items?.length || 0} 个${typeName}，请点击「保存预设」`);
  } catch (err) {
    const errorPrefix = type === 'character' ? '角色推理失败: '
      : type === 'scene' ? '场景推理失败: ' : '道具推理失败: ';
    notify(errorPrefix + err.message);
  }
}

// ========== 提示词分类管理 ==========
let promptCategoriesCache = null;

async function loadPromptCategories() {
  if (promptCategoriesCache) return promptCategoriesCache;
  try {
    promptCategoriesCache = await api('/api/prompts/categories');
    return promptCategoriesCache;
  } catch (e) {
    return [];
  }
}

function renderCategoryOptions(selectedName, includeAll = false) {
  const categories = promptCategoriesCache || [];
  let html = '';
  if (includeAll) {
    html += '<option value="全部" ' + (selectedName === '全部' ? 'selected' : '') + '>全部</option>';
  }
  categories.forEach(cat => {
    const selected = selectedName === cat.name ? 'selected' : '';
    html += `<option value="${escapeHtml(cat.name)}" ${selected}>${escapeHtml(cat.label)}</option>`;
  });
  return html;
}

function getCategoryLabel(categoryName) {
  if (!categoryName) return '其他';
  const cat = (promptCategoriesCache || []).find(c => c.name === categoryName);
  return cat ? cat.label : categoryName;
}

// ========== 提示词 ==========
async function renderPrompts() {
  let prompts = [];
  try { prompts = await api('/api/prompts'); } catch (e) {}
  await loadPromptCategories();

  // 使用 categoryLabel 进行筛选（兼容旧数据）
  const categoryList = [{ name: '全部', label: '全部' }];
  (promptCategoriesCache || []).forEach(cat => {
    categoryList.push({ name: cat.name, label: cat.label });
  });

  if (!categoryList.some(c => c.name === promptCategoryFilter)) promptCategoryFilter = '全部';
  const filteredPrompts = promptCategoryFilter === '全部'
    ? prompts
    : prompts.filter(p => (p.category || '').trim() === promptCategoryFilter);

  view.innerHTML = `
    <div>
      ${shell('我的提示词', '按业务场景管理可复用的前后缀与推理模板。',
        `<button class="btn gold" data-action="select">选择</button>
         <input class="search" placeholder="⌕ 搜索提示词标题、内容或分类..." />`)}
      <div class="chips">
        ${categoryList.map(c => `<button class="chip ${c.name === promptCategoryFilter ? 'active' : ''}" data-action="filter-prompt-category" data-category="${escapeHtml(c.name)}">${escapeHtml(c.label)}</button>`).join('')}
      </div>
      <div class="grid">
        ${addCard('添加提示词')}
        ${filteredPrompts.map(p => {
          const content = p.content || '';
          const preview = content.length > 220 ? content.slice(0, 220) + '…' : content;
          const categoryLabel = p.categoryLabel || getCategoryLabel(p.category);
          return `
          <div class="card" data-prompt-id="${p.id}">
            <p># ${escapeHtml(p.title || '未命名')}</p>
            <p class="prompt-card-preview" style="margin-top:14px">${escapeHtml(preview || '暂无内容')}</p>
            <div class="tags">
              <span class="tag teal">${escapeHtml(categoryLabel)}</span>
              <span class="prompt-card-actions">
                <button class="btn-sm" data-action="edit-prompt" data-prompt-id="${p.id}">编辑</button>
                <button class="btn-sm danger" data-action="delete-prompt" data-prompt-id="${p.id}">删除</button>
                <button class="btn-sm teal" data-action="copy" data-content="${encodeURIComponent(content)}">复制</button>
              </span>
            </div>
            <div class="meta">id:${p.id}</div>
          </div>`;
        }).join('')}
      </div>
    </div>`;
}

function destroyPromptEditor() {
  if (promptEditor) {
    try { promptEditor.toTextArea(); } catch (e) { /* 忽略销毁异常 */ }
    promptEditor = null;
  }
}

function buildMarkdownEditor(textarea) {
  const tb = (name, action, icon, title, noDisable) => ({
    name, action, className: 'prompt-tb-btn prompt-tb-' + icon + (noDisable ? ' no-disable' : ''), text: '', title
  });
  return new EasyMDE({
    element: textarea,
    spellChecker: false,
    status: false,
    autoDownloadFontAwesome: false,
    toolbar: [
      tb('bold', EasyMDE.toggleBold, 'bold', '粗体'),
      tb('italic', EasyMDE.toggleItalic, 'italic', '斜体'),
      tb('heading', EasyMDE.toggleHeadingSmaller, 'heading', '标题'),
      '|',
      tb('code', EasyMDE.toggleCodeBlock, 'code', '代码块'),
      tb('quote', EasyMDE.toggleBlockquote, 'quote', '引用'),
      tb('unordered-list', EasyMDE.toggleUnorderedList, 'ul', '无序列表'),
      tb('ordered-list', EasyMDE.toggleOrderedList, 'ol', '有序列表'),
      '|',
      tb('link', EasyMDE.drawLink, 'link', '链接'),
      tb('image', EasyMDE.drawImage, 'image', '图片'),
      '|',
      tb('preview', EasyMDE.togglePreview, 'preview', '预览', true),
      tb('side-by-side', EasyMDE.toggleSideBySide, 'side', '分屏预览', true),
      tb('fullscreen', EasyMDE.toggleFullScreen, 'fullscreen', '全屏', true)
    ],
    placeholder: '请输入内容（支持 Markdown 语法）',
    sideBySideFullscreen: false,
    renderingConfig: {
      singleLineBreaks: false,
      codeSyntaxHighlight: false
    },
    minHeight: '300px'
  });
}

function initPromptEditor() {
  if (typeof EasyMDE === 'undefined') return;
  setTimeout(() => {
    const textarea = document.getElementById('prompt-content');
    if (!textarea || promptEditor) return;
    promptEditor = buildMarkdownEditor(textarea);
  }, 100);
}

function destroyStyleEditor() {
  if (styleEditor) {
    try { styleEditor.toTextArea(); } catch (e) { /* 忽略销毁异常 */ }
    styleEditor = null;
  }
  if (styleSceneEditor) {
    try { styleSceneEditor.toTextArea(); } catch (e) { /* 忽略销毁异常 */ }
    styleSceneEditor = null;
  }
}

function initStyleEditor() {
  if (typeof EasyMDE === 'undefined') return;
  setTimeout(() => {
    const textarea = document.getElementById('style-desc');
    if (textarea && !styleEditor) {
      styleEditor = buildMarkdownEditor(textarea);
    }
    const sceneTextarea = document.getElementById('style-scene-desc');
    if (sceneTextarea && !styleSceneEditor) {
      styleSceneEditor = buildMarkdownEditor(sceneTextarea);
    }
  }, 100);
}

async function openStyleModal(styleId) {
  let style = { name: '', description: '', imageUrl: '' };
  if (styleId) {
    try {
      style = await api(`/api/styles/${styleId}`);
    } catch (e) {
      notify('加载画风失败: ' + e.message);
      return;
    }
  }
  destroyPromptEditor();
  destroyStyleEditor();
  modalRoot.innerHTML = `
    <div class="modal-back">
      <div class="modal prompt-edit-modal style-edit-modal">
        <h2>${styleId ? '编辑画风' : '新增画风'}</h2>
        <div class="form-grid">
          <input type="hidden" id="style-id" value="${styleId || ''}" />
          <input type="hidden" id="style-image-url" value="${escapeHtml(style.imageUrl || '')}" />
          <div class="field full"><label>中文名称</label><input id="style-name" value="${escapeHtml(style.name || '')}" placeholder="如：Q版精致日系" /></div>
          <div class="field full">
            <label>画风图片</label>
            <div class="style-image-upload">
              <div class="style-image-preview" id="style-image-preview">
                ${style.imageUrl
                  ? `<img src="${escapeHtml(style.imageUrl)}" alt="画风图片" />`
                  : `<span class="style-image-empty">暂无图片</span>`}
              </div>
              <div class="style-image-upload-side">
                <input type="file" id="style-image-file" accept="image/png,image/jpeg,image/webp,image/gif" />
                <div class="style-image-actions">
                  <small class="style-image-hint">支持 png / jpg / webp / gif，选择后自动上传并预览，最大 30MB</small>
                  <button type="button" class="btn-sm danger" id="style-image-remove" data-action="remove-style-image" style="${style.imageUrl ? '' : 'display:none'}">删除图片</button>
                </div>
              </div>
            </div>
          </div>
          <div class="field full">
            <label>角色画风提示词 <small style="color:#888">（用于生成角色/三视图；支持 Markdown 语法）</small></label>
            <textarea id="style-desc" class="prompt-edit-content" placeholder="输入生成角色图的画风与版式提示词">${escapeHtml(style.description || '')}</textarea>
          </div>
          <div class="field full">
            <label>场景/道具画风提示词 <small style="color:#888">（用于生成场景、道具；留空则不追加画风提示词；支持 Markdown 语法）</small></label>
            <textarea id="style-scene-desc" class="prompt-edit-content" placeholder="只填纯画风描述，不要包含人物三视图/角色版式等内容">${escapeHtml(style.sceneDescription || '')}</textarea>
          </div>
        </div>
        <div class="modal-foot">
          <button class="btn" data-close>取消</button>
          <button class="btn teal" data-save>保存</button>
        </div>
      </div>
    </div>`;
  initStyleEditor();
}

async function openPromptEditModal(promptId) {
  await loadPromptCategories();
  let prompt;
  try {
    prompt = await api(`/api/prompts/${promptId}`);
  } catch (e) {
    notify('加载提示词失败: ' + e.message);
    return;
  }
  destroyPromptEditor();
  destroyStyleEditor();
  modalRoot.innerHTML = `
    <div class="modal-back">
      <div class="modal prompt-edit-modal">
        <h2>编辑提示词</h2>
        <div class="form-grid">
          <input type="hidden" id="prompt-id" value="${prompt.id}" />
          <div class="field full"><label>标题</label><input id="prompt-title" value="${escapeHtml(prompt.title || '')}" placeholder="请输入标题" /></div>
          <div class="field"><label>分类</label><select id="prompt-category">
            ${renderCategoryOptions(prompt.category || '')}
          </select></div>
          <div class="field full">
            <label>内容 <small style="color:#888">（支持 Markdown 语法，点击右上角图标切换预览）</small></label>
            <textarea id="prompt-content" class="prompt-edit-content" placeholder="请输入内容">${escapeHtml(prompt.content || '')}</textarea>
          </div>
          <div class="field full"><small class="prompt-template-hint">分类为「推理模板」时，内容必须同时包含 ## system 和 ## user 两段。</small></div>
        </div>
        <div class="modal-foot">
          <button class="btn" data-close>取消</button>
          <button class="btn teal" data-save>保存</button>
        </div>
      </div>
    </div>`;
  
  initPromptEditor();
}

// ========== 账号池 ==========
async function renderAccounts() {
  let accounts = [];
  try { accounts = await api('/api/accounts'); } catch (e) {}

  view.innerHTML = `
    <div>
      ${shell('账号池服务管理（API）', '管理各个生成服务的开启状态及快捷操作。',
        `<button class="btn" data-action="export">⇩</button>
         <button class="btn" data-action="export">⇧</button>`)}
      <div class="grid">
        ${accounts.map(a => `
          <div class="card service-card ${a.enabled ? '' : 'off'}" data-account-id="${a.id}">
            <div class="brandline">
              <span>◉ ${a.displayName || a.name || '未命名'}</span>
              <span class="switch ${a.enabled ? 'on' : ''}" data-action="toggle-account" data-id="${a.id}"></span>
            </div>
            <p>${a.protocol || 'openai'} 协议</p>
            <div class="tags">
              ${(a.capabilities || []).map(c => `<span class="tag">${c === 'TEXT' ? '文本' : '图像'}</span>`).join('')}
            </div>
            <div class="status">${a.enabled ? '● 服务可用' : '○ 服务已关闭'}</div>
            <button class="btn" style="width:100%" data-action="account-settings" data-id="${a.id}">密钥与设置</button>
          </div>
        `).join('')}
        <div class="card service-card">
          <div class="brandline"><span>♛ VIP 自定义线路</span><span class="switch on"></span></div>
          <p>需激活 VIP，添加自备中转线路，支持文本推理与图像生成。</p>
          <div class="status">● 已配置 文本2 · 图像1</div>
          <button class="btn gold" style="width:100%" data-action="custom-line">管理自定义线路</button>
        </div>
        ${addCard('添加账号')}
      </div>
    </div>`;
}

// ========== 分镜台 ==========
function stopStoryPolling() {
  if (storyPollTimer) {
    clearInterval(storyPollTimer);
    storyPollTimer = null;
  }
}

function ensureStoryPolling(hasActive) {
  if (!hasActive) {
    stopStoryPolling();
    return;
  }
  if (!storyPollTimer) {
    storyPollTimer = setInterval(() => {
      if (currentView !== 'story' || !currentNovelId) {
        stopStoryPolling();
        return;
      }
      renderStory();
    }, 2000);
  }
}

function hasActiveShots(shots) {
  return (shots || []).some(s => s.state === 'INFERRING' || s.state === 'GENERATING');
}

function shotStateLabel(state) {
  const labels = {
    PENDING: '待处理',
    INFERRING: '推理中',
    INFERRED: '已推理',
    GENERATING: '生图中',
    GENERATED: '已生图',
    FAILED: '失败'
  };
  return labels[state] || state || '';
}

function modelSupportsReference(model) {
  const caps = Array.isArray(model?.capabilities) ? model.capabilities : [];
  return caps.includes('IMAGE_EDIT') || caps.includes('IMAGE_COMPOSE');
}

function findImageModelOption(models, modelId) {
  const id = String(modelId || '').trim();
  if (!id) return null;
  return (models || []).find(m => m.id === id || m.modelId === id) || { id, capabilities: [] };
}

function getShotReferenceUrls(shot, presetItems) {
  const highlights = getShotHighlightItems(shot);
  if (!highlights.length) return [];
  const keys = new Set(highlights.map(h => `${h.type}:${h.name}`));
  const urls = [];
  (presetItems || []).forEach(it => {
    if (!keys.has(`${it.type}:${it.name}`)) return;
    const url = (it.imageUrl || '').trim();
    if (!/^https?:\/\//i.test(url)) return;
    if (!urls.includes(url)) urls.push(url);
  });
  return urls;
}

function buildShotReferenceContext(shot, presetItems, imageModel) {
  const referenceUrls = getShotReferenceUrls(shot, presetItems);
  const hasHighlights = getShotHighlightItems(shot).length > 0;
  const hasModel = !!imageModel;
  const modelSupports = hasModel && modelSupportsReference(imageModel);
  return {
    referenceUrls,
    referenceCount: referenceUrls.length,
    hasHighlights,
    hasModel,
    modelSupports,
    modelId: imageModel ? imageModel.id : ''
  };
}

function renderShotGenerateButton(shot, refCtx) {
  const state = shot.state || '';
  const hasPrompt = !!(shot.promptText && String(shot.promptText).trim());
  const ctx = refCtx || {
    referenceCount: 0, hasHighlights: false, hasModel: false, modelSupports: false, modelId: ''
  };
  let label = state === 'GENERATED' ? '再抽一张' : '生图';
  let disabled = false;
  let title = '';
  if (state === 'GENERATING') {
    label = '生图中';
    disabled = true;
    title = '正在生成图片';
  } else if (state === 'INFERRING') {
    label = '推理中';
    disabled = true;
    title = '正在推理，完成后可生图';
  } else if (!hasPrompt) {
    disabled = true;
    title = '请先推理生成图片描述词';
  } else if (!ctx.hasModel) {
    disabled = true;
    title = '请先在漫画设置中选择支持图生图的图片模型';
  } else if (!ctx.modelSupports) {
    disabled = true;
    title = `当前图片模型 ${ctx.modelId} 不支持垫图，请到漫画设置更换支持图生图的模型（如 gpt-image-2.5 / 2.6）`;
  } else if (ctx.referenceCount === 0) {
    disabled = true;
    title = ctx.hasHighlights
      ? '高亮预设项缺少公网主图，请先上传预设主图（可点预设面板「一键链接」）'
      : '该分镜未匹配到高亮预设项，请先点击预设列高亮角色/场景/道具';
  } else if (state === 'GENERATED') {
    label = '再抽一张';
    title = `保留现有图片，使用 ${ctx.referenceCount} 张预设垫图再抽一张`;
  } else if (state === 'INFERRED' || state === 'FAILED') {
    label = '生图';
    title = `使用 ${ctx.referenceCount} 张预设垫图图生图`;
  } else {
    disabled = true;
    title = '请先推理生成图片描述词';
  }
  return `<button class="btn-sm" data-action="generate-shot" data-shot-id="${shot.id}" title="${escapeHtml(title)}" ${disabled ? 'disabled' : ''}>${label}</button>`;
}

function renderShotReferenceHint(shot, refCtx) {
  if (!refCtx || refCtx.referenceCount <= 0) return '';
  return `<span class="shot-ref-hint" title="将使用高亮角色/场景/道具的预设主图作为垫图进行图生图">使用 ${refCtx.referenceCount} 张预设垫图</span>`;
}

function getStoryPresetItems(preset) {
  const items = [];
  const groups = [
    ['CHARACTER', 'characters', 'character'],
    ['SCENE', 'scenes', 'scene'],
    ['PROP', 'props', 'prop']
  ];
  groups.forEach(([type, key, cls]) => {
    (preset?.[key] || []).forEach(it => {
      const name = (it?.name || '').trim();
      if (!name) return;
      items.push({
        type,
        cls,
        name,
        imageUrl: (it.imageUrl || '').trim(),
        description: (it.description || '').trim()
      });
    });
  });
  return items;
}

function getShotHighlightItems(shot) {
  return (shot?.presetHighlights || [])
    .filter(h => h && h.type && String(h.name || '').trim())
    .map(h => ({ type: String(h.type).toUpperCase(), name: String(h.name).trim() }));
}

/**
 * 兜底：接口未返回高亮（例如历史数据）时，按当前推理词与预设名称直接匹配，
 * 保证进入分镜台时已有推理词也能立即显示高亮。
 */
function matchPresetItemsToText(presetItems, text) {
  const lower = String(text || '').toLowerCase();
  if (!lower) return [];
  const seen = new Set();
  const result = [];
  (presetItems || []).forEach(it => {
    const name = String(it?.name || '').trim();
    if (!name) return;
    if (!lower.includes(name.toLowerCase())) return;
    const type = String(it.type || '').toUpperCase();
    if (!type) return;
    const key = `${type}:${name}`;
    if (seen.has(key)) return;
    seen.add(key);
    result.push({ type, name });
  });
  return result;
}

function presetTypeLabel(type) {
  return ({ CHARACTER: '角色', SCENE: '场景', PROP: '道具' })[type] || '预设';
}

function presetTypeClass(type) {
  return String(type || '').toLowerCase();
}

/**
 * 把提示词文本中与已高亮预设（角色/场景/道具）名称一致的部分包上 mark。
 * 同一位置命中多个名称时优先匹配更长名称，避免短名称截断长名称。
 */
function buildPresetHighlightHtml(text, highlightItems) {
  const source = String(text ?? '');
  const entries = (highlightItems || [])
    .filter(h => h && h.type && String(h.name || '').trim())
    .map(h => ({
      type: String(h.type).toUpperCase(),
      cls: presetTypeClass(h.type),
      name: String(h.name).trim(),
      needle: String(h.name).trim().toLowerCase()
    }))
    .filter(h => h.needle)
    .sort((a, b) => b.name.length - a.name.length);
  if (!source || !entries.length) return escapeHtml(source);

  const lower = source.toLowerCase();
  let html = '';
  let buffer = '';
  let i = 0;
  while (i < source.length) {
    let hit = null;
    for (const entry of entries) {
      if (lower.startsWith(entry.needle, i)) {
        hit = entry;
        break;
      }
    }
    if (hit) {
      if (buffer) {
        html += escapeHtml(buffer);
        buffer = '';
      }
      const chunk = source.slice(i, i + hit.name.length);
      const title = `预设${presetTypeLabel(hit.type)}：${hit.name}（点击预设列徽章可切换）`;
      html += `<mark class="preset-mark preset-mark--${hit.cls}" title="${escapeHtml(title)}">${escapeHtml(chunk)}</mark>`;
      i += hit.name.length;
    } else {
      buffer += source[i];
      i += 1;
    }
  }
  if (buffer) html += escapeHtml(buffer);
  return html;
}

function getRowHighlightItems(textarea) {
  const row = textarea?.closest?.('tr[data-shot-id]');
  if (!row) return [];
  return Array.from(row.querySelectorAll('.col-preset .preset-badge.highlighted'))
    .map(el => ({
      type: String(el.dataset.type || '').toUpperCase(),
      name: String(el.dataset.name || '').trim()
    }))
    .filter(h => h.type && h.name);
}

function syncPromptBackdropScroll(textarea) {
  const backdrop = textarea?.closest?.('.prompt-cell-wrap, .full-prompt-editor-wrap')
    ?.querySelector('.prompt-highlight-backdrop');
  if (!backdrop) return;
  backdrop.scrollTop = textarea.scrollTop;
  backdrop.scrollLeft = textarea.scrollLeft;
}

function refreshPromptHighlight(textarea, highlightItems) {
  if (!textarea) return;
  const backdrop = textarea.closest('.prompt-cell-wrap, .full-prompt-editor-wrap')
    ?.querySelector('.prompt-highlight-backdrop');
  if (!backdrop) return;
  const items = highlightItems || getRowHighlightItems(textarea);
  backdrop.innerHTML = buildPresetHighlightHtml(textarea.value || '', items);
  syncPromptBackdropScroll(textarea);
}

function applyPresetHighlightsToRow(shotId, highlights) {
  const row = document.querySelector(`tr[data-shot-id="${shotId}"]`);
  if (!row) return;
  const activeKeys = new Set(
    (highlights || [])
      .filter(h => h && h.type && h.name)
      .map(h => `${String(h.type).toUpperCase()}:${String(h.name).trim()}`)
  );
  row.querySelectorAll('.col-preset .preset-badge').forEach(el => {
    const key = `${String(el.dataset.type || '').toUpperCase()}:${String(el.dataset.name || '').trim()}`;
    el.classList.toggle('highlighted', activeKeys.has(key));
  });
  const textarea = row.querySelector('.prompt-cell-edit');
  if (textarea) refreshPromptHighlight(textarea);
}

function renderShotPresetCell(shot, presetItems) {
  if (!presetItems.length) {
    return '<span class="muted">暂无预设</span>';
  }
  const highlighted = new Set(
    getShotHighlightItems(shot).map(h => `${h.type}:${h.name}`)
  );
  return `<div class="cell-tags preset-badges">
    ${presetItems.map(it => {
      const active = highlighted.has(`${it.type}:${it.name}`);
      const imageAttr = it.imageUrl ? ` data-image-url="${escapeHtml(it.imageUrl)}"` : '';
      const titleParts = [it.description];
      if (active) titleParts.push(it.imageUrl ? '已匹配 · 生图将用于垫图' : '已匹配 · 暂无公网预设图');
      else titleParts.push('点击切换高亮');
      if (it.imageUrl) titleParts.push('悬停预览');
      const title = titleParts.filter(Boolean).join(' · ');
      return `<span class="preset-badge preset-badge--${it.cls}${active ? ' highlighted' : ''}"
        data-action="toggle-preset-highlight"
        data-shot-id="${shot.id}"
        data-type="${it.type}"
        data-name="${escapeHtml(it.name)}"${imageAttr}
        title="${escapeHtml(title)}">${active ? '<span class="preset-badge-check">✓</span>' : ''}${escapeHtml(it.name)}</span>`;
    }).join('')}
  </div>`;
}

function renderShotPromptCell(shot) {
  const text = shot.promptText || '';
  const highlighted = buildPresetHighlightHtml(text, getShotHighlightItems(shot));
  return `<div class="prompt-cell-wrap">
    <div class="prompt-highlight-backdrop" aria-hidden="true">${highlighted}</div>
    <textarea class="cell-edit prompt-cell-edit" data-shot-id="${shot.id}" data-field="promptText" spellcheck="false" title="失焦自动保存">${escapeHtml(text)}</textarea>
    <button class="prompt-zoom-btn" type="button" data-action="open-prompt-modal" data-shot-id="${shot.id}" title="放大查看/编辑完整提示词" aria-label="放大查看完整提示词">
      <svg viewBox="0 0 24 24" width="13" height="13" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round"><circle cx="10.5" cy="10.5" r="6.5"></circle><path d="M15.5 15.5L21 21"></path></svg>
    </button>
  </div>`;
}

function loadStoryColumnWidths() {
  try {
    const raw = localStorage.getItem(STORY_COL_WIDTHS_KEY);
    if (!raw) return null;
    const arr = JSON.parse(raw);
    if (!Array.isArray(arr) || arr.length !== 7) return null;
    const nums = arr.map(Number);
    if (nums.some(n => !isFinite(n) || n <= 0)) return null;
    const sum = nums.reduce((a, b) => a + b, 0);
    if (Math.abs(sum - 100) > 0.5) return null;
    return nums;
  } catch (e) {
    return null;
  }
}

function applyStoryColumnWidths() {
  const ths = document.querySelectorAll('.storyboard-table thead th');
  if (ths.length !== 7) return;
  const widths = loadStoryColumnWidths();
  if (!widths) return;
  ths.forEach((th, idx) => { th.style.width = widths[idx] + '%'; });
}

function saveStoryColumnWidths(widthsPx, totalWidth) {
  if (!Array.isArray(widthsPx) || widthsPx.length !== 7 || !totalWidth) return;
  const pct = widthsPx.map(w => Number(((w / totalWidth) * 100).toFixed(3)));
  const sum = pct.reduce((a, b) => a + b, 0);
  pct[6] = Number((pct[6] + (100 - sum)).toFixed(3));
  try {
    localStorage.setItem(STORY_COL_WIDTHS_KEY, JSON.stringify(pct));
  } catch (e) { /* 忽略本地存储异常 */ }
}

function stopStoryColumnResize() {
  const st = storyColResizeState;
  if (!st) return;
  storyColResizeState = null;
  if (st.handle) st.handle.classList.remove('active');
  document.body.classList.remove('col-resizing');
  saveStoryColumnWidths(st.currentWidths, st.totalWidth);
}

function loadStoryRowHeights() {
  try {
    const raw = localStorage.getItem(STORY_ROW_HEIGHTS_KEY);
    if (!raw) return {};
    const obj = JSON.parse(raw);
    return obj && typeof obj === 'object' && !Array.isArray(obj) ? obj : {};
  } catch (e) {
    return {};
  }
}

function applyStoryRowHeights() {
  const map = loadStoryRowHeights();
  document.querySelectorAll('.storyboard-table tbody tr[data-shot-id]').forEach(tr => {
    const h = Number(map[tr.dataset.shotId]);
    if (isFinite(h) && h >= 56 && h <= 600) {
      tr.style.setProperty('--shot-row-h', h + 'px');
    }
  });
}

function saveStoryRowHeight(shotId, height) {
  if (!shotId || !isFinite(height)) return;
  const map = loadStoryRowHeights();
  map[shotId] = Math.round(height);
  try {
    localStorage.setItem(STORY_ROW_HEIGHTS_KEY, JSON.stringify(map));
  } catch (e) { /* 忽略本地存储异常 */ }
}

function stopStoryRowResize() {
  const st = storyRowResizeState;
  if (!st) return;
  storyRowResizeState = null;
  document.body.classList.remove('row-resizing');
  saveStoryRowHeight(st.shotId, st.currentHeight);
}

function clearStorySelection() {
  selectedStoryShotId = null;
  storySelectionNovelId = null;
}

function syncStoryRowSelection() {
  document.querySelectorAll('.storyboard-table tbody tr[data-shot-id]').forEach(tr => {
    const isSelected = selectedStoryShotId != null && Number(tr.dataset.shotId) === Number(selectedStoryShotId);
    tr.classList.toggle('selected', isSelected);
  });
  const hasSelection = selectedStoryShotId != null && !!document.querySelector('.storyboard-table tbody tr.selected');
  document.querySelectorAll('[data-action="insert-shot-before"], [data-action="insert-shot-after"]').forEach(btn => {
    btn.disabled = !hasSelection;
    btn.title = hasSelection ? '对当前选中的分镜插入新分镜' : '请先点击选中一行分镜';
  });
}

function toggleStoryRowSelection(shotId) {
  if (selectedStoryShotId != null && Number(selectedStoryShotId) === Number(shotId)) {
    selectedStoryShotId = null;
  } else {
    selectedStoryShotId = Number(shotId);
  }
  syncStoryRowSelection();
}

function fitStoryMainImage(cell) {
  if (!cell) return;
  const img = cell.querySelector('.main-thumb');
  if (!img) return;
  const w = cell.clientWidth;
  const h = cell.clientHeight;
  if (w <= 0 || h <= 0) return;
  img.style.width = w + 'px';
  img.style.height = h + 'px';
}

function observeStoryMainImages() {
  if (storyMainImageResizeObserver) {
    storyMainImageResizeObserver.disconnect();
    storyMainImageResizeObserver = null;
  }
  const cells = Array.from(document.querySelectorAll('.storyboard-table .main-image-cell'));
  if (!cells.length) return;
  cells.forEach(fitStoryMainImage);
  if (typeof ResizeObserver === 'undefined') return;
  storyMainImageResizeObserver = new ResizeObserver(entries => {
    entries.forEach(entry => fitStoryMainImage(entry.target));
  });
  cells.forEach(cell => storyMainImageResizeObserver.observe(cell));
}

async function renderStory() {
  if (!currentNovelId) {
    stopStoryPolling();
    view.innerHTML = shell('小说分镜台', '请先选择一个小说。可在"小说库"中点击卡片进入。');
    return;
  }

  const token = ++storyRenderToken;
  const novelId = currentNovelId;
  const page = storyPage;
  const size = storyPageSize;

  let shots = [];
  let total = 0;
  let shotsLoaded = false;
  try {
    const result = await api(`/api/shots?novelId=${novelId}&page=${page}&size=${size}`);
    if (token !== storyRenderToken) return; // 已有更新的渲染请求，丢弃本次结果
    shots = result.data || [];
    total = result.total || 0;
    storyTotal = total;
    shotsLoaded = true;
  } catch (e) {}
  let novel = null;
  try { novel = await api(`/api/novels/${novelId}`); } catch (e) {}
  if (token !== storyRenderToken) return;
  let preset = null;
  try { preset = await api(`/api/presets?novelId=${novelId}`); } catch (e) {}
  if (token !== storyRenderToken) return;
  let storySetting = null;
  try { storySetting = await api(`/api/comic-settings?novelId=${novelId}`); } catch (e) {}
  if (token !== storyRenderToken) return;
  let storyImageModels = [];
  try { storyImageModels = await api('/api/gateway/models?capability=IMAGE_GEN'); } catch (e) {}
  if (token !== storyRenderToken) return;
  const configuredImageModelId = String(storySetting?.imageModelId || '').trim();
  const activeImageModel = configuredImageModelId
    ? findImageModelOption(storyImageModels, configuredImageModelId)
    : null;
  const presetItems = getStoryPresetItems(preset);
  const displayShots = shots.map(s => {
    const stored = getShotHighlightItems(s);
    if (stored.length || !s.promptText) return s;
    const matched = matchPresetItemsToText(presetItems, s.promptText);
    return matched.length ? { ...s, presetHighlights: matched } : s;
  });

  if (storySelectionNovelId !== novelId) {
    clearStorySelection();
    storySelectionNovelId = novelId;
  }
  if (selectedStoryShotId != null && !displayShots.some(s => Number(s.id) === Number(selectedStoryShotId))) {
    selectedStoryShotId = null;
  }
  const hasSelectedShot = selectedStoryShotId != null;
  const insertDisabledTitle = hasSelectedShot ? '对当前选中的分镜插入新分镜' : '请先点击选中一行分镜';
  const totalPages = storyPageSize > 0 ? Math.ceil(total / storyPageSize) : 1;

  view.innerHTML = `
    <div class="story-view">
      ${shell('小说分镜台', `《${novel ? novel.title : '未命名'}》 · 共 ${total} 个分镜`,
        `<button class="btn" data-action="insert-shot-before" ${hasSelectedShot ? '' : 'disabled'} title="${insertDisabledTitle}">↑ 上方插入</button>
         <button class="btn" data-action="insert-shot-after" ${hasSelectedShot ? '' : 'disabled'} title="${insertDisabledTitle}">↓ 下方插入</button>
         <button class="btn" data-action="batch-infer">批量推理</button>
         <button class="btn teal" data-action="batch-generate">批量生图</button>
         <button class="btn" data-action="comic-settings">漫画设置</button>
         <button class="btn gold" data-action="export-comic" title="导出全部分镜主图为 ZIP，按 001~00n 命名">导出漫画</button>`)}
      <div class="storyboard">
        <table class="storyboard-table">
          <thead>
            <tr>
              <th class="col-seq">序号<span class="col-resizer" data-col-index="0" title="拖动调整列宽"></span></th>
              <th class="col-content">画面内容<span class="col-resizer" data-col-index="1" title="拖动调整列宽"></span></th>
              <th class="col-preset">预设 <button class="btn-sm" data-action="open-preset-panel" title="设置预设">⚙</button><span class="col-resizer" data-col-index="2" title="拖动调整列宽"></span></th>
              <th class="col-prompt">图片描述词<span class="col-resizer" data-col-index="3" title="拖动调整列宽"></span></th>
              <th class="col-main">主图<span class="col-resizer" data-col-index="4" title="拖动调整列宽"></span></th>
              <th class="col-alt">备选图<span class="col-resizer" data-col-index="5" title="拖动调整列宽"></span></th>
              <th class="col-op">操作</th>
            </tr>
          </thead>
          <tbody>
            ${displayShots.length === 0 ? `<tr><td colspan="7" class="empty-row">暂无分镜，请从"小说库"打开小说并点击"导入剧本"</td></tr>` : ''}
            ${displayShots.map(s => {
              const refCtx = buildShotReferenceContext(s, presetItems, activeImageModel);
              return `
              <tr data-shot-id="${s.id}" class="${Number(selectedStoryShotId) === Number(s.id) ? 'selected' : ''}">
                <td class="col-seq"><span class="seq-num">${s.sequence}</span></td>
                <td class="col-content"><textarea class="cell-edit" data-shot-id="${s.id}" data-field="originalText" title="失焦自动保存">${escapeHtml(s.originalText || '')}</textarea></td>
                <td class="col-preset">${renderShotPresetCell(s, presetItems)}</td>
                <td class="col-prompt">${renderShotPromptCell(s)}</td>
                <td class="col-main">
                  <div class="main-image-cell">
                    ${s.mainImageUrl
                      ? `<img src="${escapeHtml(s.mainImageUrl)}" class="main-thumb" data-shot-id="${s.id}" data-image-url="${escapeHtml(s.mainImageUrl)}" data-action="open-image-preview" title="点击预览图片" />`
                      : `<div class="empty-main">暂无主图</div>`}
                  </div>
                </td>
                <td class="col-alt">
                  <div class="alt-images-cell">
                    ${(s.altImageUrls || []).map(url =>
                      `<img src="${escapeHtml(url)}" class="alt-thumb ${s.mainImageUrl === url ? 'selected' : ''}"
                         data-shot-id="${s.id}" data-image-url="${escapeHtml(url)}" data-action="open-image-preview"
                         title="点击预览图片" />`
                    ).join('')}
                    ${(s.altImageUrls || []).length === 0 ? '<div class="empty-alt">待生成</div>' : ''}
                  </div>
                </td>
                <td class="col-op">
                  <div class="cell-actions">
                    <button class="btn-sm teal" data-action="infer-shot" data-shot-id="${s.id}" title="推理提示词" ${(s.state === 'INFERRING' || s.state === 'GENERATING') ? 'disabled' : ''}>${s.state === 'INFERRING' ? '推理中' : '推理词'}</button>
                    ${renderShotGenerateButton(s, refCtx)}
                    <button class="btn-sm" data-action="edit-shot" data-shot-id="${s.id}" title="编辑分镜">编辑</button>
                    <button class="btn-sm danger" data-action="delete-shot" data-shot-id="${s.id}" title="删除分镜">删除</button>
                  </div>
                  <div class="shot-status-line">
                    <span class="shot-state state-${escapeHtml(String(s.state || '').toLowerCase())}">${escapeHtml(shotStateLabel(s.state))}</span>
                    ${renderShotReferenceHint(s, refCtx)}
                    ${s.errorMessage ? `<span class="shot-error" title="${escapeHtml(s.errorMessage)}">${escapeHtml(s.errorMessage)}</span>` : ''}
                  </div>
                </td>
              </tr>
            `;
            }).join('')}
          </tbody>
        </table>
      </div>
      <div class="bottom-bar pagination-bar">
        <div class="pagination-info">
          <span>共 <b style="color:var(--teal)">${total}</b> 条</span>
          <span>每页</span>
          <select class="page-size-select" data-action="change-page-size">
            <option value="10" ${storyPageSize === 10 ? 'selected' : ''}>10</option>
            <option value="20" ${storyPageSize === 20 ? 'selected' : ''}>20</option>
            <option value="50" ${storyPageSize === 50 ? 'selected' : ''}>50</option>
            <option value="100" ${storyPageSize === 100 ? 'selected' : ''}>100</option>
            <option value="0" ${storyPageSize === 0 ? 'selected' : ''}>全部</option>
          </select>
          <span>条</span>
        </div>
        <div class="pagination-controls">
          <button class="btn" data-action="first-page" ${storyPage <= 1 ? 'disabled' : ''}>首页</button>
          <button class="btn" data-action="prev-page" ${storyPage <= 1 ? 'disabled' : ''}>上一页</button>
          <span class="page-indicator">${storyPageSize > 0 ? `第 ${storyPage} / ${totalPages} 页` : '全部'}</span>
          <button class="btn" data-action="next-page" ${storyPageSize <= 0 || storyPage >= totalPages ? 'disabled' : ''}>下一页</button>
          <button class="btn" data-action="last-page" ${storyPageSize <= 0 || storyPage >= totalPages ? 'disabled' : ''}>末页</button>
        </div>
      </div>
    </div>`;

  applyStoryColumnWidths();
  applyStoryRowHeights();
  observeStoryMainImages();

  if (shotsLoaded) {
    ensureStoryPolling(hasActiveShots(shots));
  }
}

// ========== 弹窗 ==========
function openModal(title, body) {
  modalRoot.innerHTML = `
    <div class="modal-back">
      <div class="modal">
        <h2>${title}</h2>
        ${body}
        <div class="modal-foot">
          <button class="btn" data-close>取消</button>
          <button class="btn teal" data-save>保存</button>
        </div>
      </div>
    </div>`;
}

function notify(msg) {
  toast.textContent = msg;
  toast.classList.add('show');
  clearTimeout(notify._timer);
  notify._timer = setTimeout(() => toast.classList.remove('show'), 2200);
}

/**
 * 统一确认弹窗（替代浏览器原生 confirm）
 */
function showConfirm(options = {}) {
  const {
    title = '请确认操作',
    message = '',
    confirmText = '确定',
    cancelText = '取消',
    tone = 'danger'
  } = typeof options === 'string' ? { message: options } : options;

  return new Promise(resolve => {
    let root = document.getElementById('confirm-root');
    if (!root) {
      root = document.createElement('div');
      root.id = 'confirm-root';
      document.body.appendChild(root);
    }
    const icons = {
      danger: '<svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M3 6h18"/><path d="M8 6V4h8v2"/><path d="M19 6l-1 14H6L5 6"/><path d="M10 11v6"/><path d="M14 11v6"/></svg>',
      warning: '<svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M10.3 3.9L1.8 18a2 2 0 0 0 1.7 3h17a2 2 0 0 0 1.7-3L13.7 3.9a2 2 0 0 0-3.4 0z"/><line x1="12" y1="9" x2="12" y2="13"/><line x1="12" y1="17" x2="12.01" y2="17"/></svg>',
      info: '<svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="10"/><line x1="12" y1="16" x2="12" y2="12"/><line x1="12" y1="8" x2="12.01" y2="8"/></svg>'
    };
    root.innerHTML = `
      <div class="confirm-back">
        <div class="confirm-dialog tone-${escapeHtml(tone)}" role="alertdialog" aria-modal="true">
          <div class="confirm-icon">${icons[tone] || icons.warning}</div>
          <div class="confirm-content">
            <h3>${escapeHtml(title)}</h3>
            ${message ? `<p>${escapeHtml(message)}</p>` : ''}
          </div>
          <div class="confirm-actions">
            <button type="button" class="btn confirm-cancel">${escapeHtml(cancelText)}</button>
            <button type="button" class="btn confirm-ok ${tone === 'danger' ? 'danger' : 'teal'}">${escapeHtml(confirmText)}</button>
          </div>
        </div>
      </div>`;

    const back = root.querySelector('.confirm-back');
    const okBtn = root.querySelector('.confirm-ok');
    const cancelBtn = root.querySelector('.confirm-cancel');
    let settled = false;
    const finish = value => {
      if (settled) return;
      settled = true;
      document.removeEventListener('keydown', onKey);
      root.innerHTML = '';
      resolve(value);
    };
    const onKey = e => {
      if (e.key === 'Escape') { e.preventDefault(); finish(false); }
      if (e.key === 'Enter') { e.preventDefault(); finish(true); }
    };
    okBtn.addEventListener('click', () => finish(true));
    cancelBtn.addEventListener('click', () => finish(false));
    back.addEventListener('mousedown', e => { if (e.target === back) finish(false); });
    document.addEventListener('keydown', onKey);
    setTimeout(() => okBtn.focus(), 0);
  });
}

function parseDownloadFilename(disposition, fallback) {
  if (!disposition) return fallback;
  const utf8Match = disposition.match(/filename\*\s*=\s*UTF-8''([^;]+)/i);
  if (utf8Match && utf8Match[1]) {
    try {
      return decodeURIComponent(utf8Match[1].trim().replace(/^"|"$/g, ''));
    } catch (e) {}
  }
  const plainMatch = disposition.match(/filename\s*=\s*"?([^";]+)"?/i);
  if (plainMatch && plainMatch[1]) return plainMatch[1].trim();
  return fallback;
}

async function exportComic(target) {
  if (!currentNovelId) {
    notify('请先选择小说');
    return;
  }
  if (target && target.disabled) return;
  const originalText = target ? target.textContent : '导出漫画';
  if (target) {
    target.disabled = true;
    target.textContent = '导出中...';
  }
  try {
    const resp = await fetch(`${API_BASE}/api/shots/export?novelId=${encodeURIComponent(currentNovelId)}`, {
      cache: 'no-store'
    });
    if (!resp.ok) {
      const err = await resp.json().catch(() => ({ error: '导出失败' }));
      throw new Error(err.message || err.error || `导出失败 (HTTP ${resp.status})`);
    }
    const blob = await resp.blob();
    const filename = parseDownloadFilename(
      resp.headers.get('Content-Disposition') || '',
      `漫画-${currentNovelId}.zip`
    );
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = filename;
    document.body.appendChild(link);
    link.click();
    link.remove();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
    const exported = parseInt(resp.headers.get('X-Exported-Count') || '0', 10);
    const skipped = parseInt(resp.headers.get('X-Skipped-Count') || '0', 10);
    if (exported > 0) {
      const range = `001~${String(exported).padStart(3, '0')}`;
      notify(skipped > 0
        ? `已导出 ${exported} 张漫画图片（${range}，跳过 ${skipped} 个无图或下载失败的分镜）`
        : `已导出 ${exported} 张漫画图片（${range}）`);
    } else {
      notify('漫画已导出');
    }
  } catch (e) {
    notify('导出失败: ' + (e.message || '未知错误'));
  } finally {
    if (target && target.isConnected) {
      target.disabled = false;
      target.textContent = originalText;
    }
  }
}

/**
 * 打开小说详情编辑弹窗（参照设计稿 4.3 小说详情）
 * - 编辑标题 / 内容
 * - 清理序号（去除行首的 "1." / "第1章" / "【1】" 等）
 * - 导入剧本（按行拆分为分镜，一行一个分镜）
 */
async function openNovelDetail(novelId) {
  let novel;
  try {
    novel = await api(`/api/novels/${novelId}`);
  } catch (e) {
    notify('加载小说失败: ' + e.message);
    return;
  }
  if (!novel || !novel.id) {
    notify('小说不存在');
    return;
  }

  modalRoot.innerHTML = `
    <div class="modal-back novel-detail-back">
      <div class="modal novel-detail-modal">
        <div class="novel-detail-head">
          <h2>${novel.title || '未命名'}</h2>
          <div class="novel-detail-tags">
            ${novel.vip ? '<span class="tag gold">VIP</span>' : ''}
            ${novel.source ? `<span class="tag teal">${novel.source}</span>` : ''}
            <span class="tag">ID: ${novel.id}</span>
          </div>
        </div>

        <div class="novel-detail-toolbar">
          <label class="novel-detail-label">书名</label>
          <input id="novel-detail-title" class="novel-detail-title-input"
                 value="${escapeHtml(novel.title || '')}" placeholder="请输入书名" />
          <div class="novel-detail-actions">
            <button class="btn" data-action="clean-numbers" data-novel-id="${novel.id}">清理序号</button>
            <button class="btn teal" data-action="import-shots" data-novel-id="${novel.id}">导入剧本</button>
          </div>
        </div>

        <div class="novel-detail-body">
          <label class="novel-detail-label">小说内容 <small style="color:#888">（每行将作为一个分镜段落；可点击右上角"清理序号"去除行首编号；"导入剧本"后自动进入分镜台）</small></label>
          <textarea id="novel-detail-content" class="novel-detail-content"
                    placeholder="在此粘贴或编辑小说内容，一行一段...">${escapeHtml(novel.content || '')}</textarea>
        </div>

        <div class="modal-foot">
          <span id="novel-detail-hint" style="margin-right:auto;color:#888;font-size:12px"></span>
          <button class="btn" data-close>取消</button>
          <button class="btn gold" data-action="save-novel-detail" data-novel-id="${novel.id}">保存</button>
        </div>
      </div>
    </div>`;
}

function escapeHtml(s) {
  return String(s).replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
}

// ========== 事件处理 ==========
// 分镜表格：拖动分隔线调整列宽 / 拖动行底边调整行高
function startStoryColumnResize(table, index, clientX, handle) {
  if (!table) return false;
  const ths = Array.from(table.querySelectorAll('thead th'));
  if (!Number.isInteger(index) || index < 0 || index >= ths.length - 1) return false;
  const widths = ths.map(th => th.getBoundingClientRect().width);
  const totalWidth = widths.reduce((a, b) => a + b, 0);
  if (!totalWidth) return false;
  storyColResizeState = {
    table,
    ths,
    index,
    startX: clientX,
    startWidths: widths,
    currentWidths: widths.slice(),
    totalWidth,
    handle: handle || null
  };
  if (handle) handle.classList.add('active');
  document.body.classList.add('col-resizing');
  return true;
}

document.addEventListener('mousedown', (e) => {
  const target = e.target;
  const handle = target && target.closest ? target.closest('.col-resizer') : null;
  if (handle) {
    const table = handle.closest('.storyboard-table');
    if (!table) return;
    const index = parseInt(handle.dataset.colIndex, 10);
    if (startStoryColumnResize(table, index, e.clientX, handle)) {
      e.preventDefault();
    }
    return;
  }

  const td = target && target.closest ? target.closest('.storyboard-table tbody td') : null;
  if (!td) return;
  const tr = td.closest('tr[data-shot-id]');
  if (!tr) return;
  const rect = td.getBoundingClientRect();

  // 行底边：上下拖动调整行高
  if (e.clientY >= rect.bottom - 8 && e.clientY <= rect.bottom + 8) {
    e.preventDefault();
    storyRowResizeState = {
      tr,
      shotId: tr.dataset.shotId,
      startY: e.clientY,
      startHeight: tr.getBoundingClientRect().height,
      currentHeight: tr.getBoundingClientRect().height
    };
    document.body.classList.add('row-resizing');
    return;
  }

  // 列右边界：左右拖动调整列宽（表体单元格边界也可拖动）
  if (e.clientX >= rect.right - 8 && e.clientX <= rect.right + 4) {
    const table = td.closest('.storyboard-table');
    if (startStoryColumnResize(table, td.cellIndex, e.clientX, null)) {
      e.preventDefault();
    }
  }
});

document.addEventListener('mousemove', (e) => {
  if (storyRowResizeState) {
    const st = storyRowResizeState;
    if (!document.contains(st.tr)) {
      stopStoryRowResize();
      return;
    }
    const nextHeight = Math.max(56, Math.min(600, st.startHeight + (e.clientY - st.startY)));
    st.currentHeight = nextHeight;
    st.tr.style.setProperty('--shot-row-h', nextHeight + 'px');
    return;
  }
  const st = storyColResizeState;
  if (!st) return;
  if (!document.contains(st.table)) {
    stopStoryColumnResize();
    return;
  }
  const i = st.index;
  const minWidth = 48;
  const pairSum = st.startWidths[i] + st.startWidths[i + 1];
  const maxFirst = Math.max(minWidth, pairSum - minWidth);
  const nextFirst = Math.max(minWidth, Math.min(maxFirst, st.startWidths[i] + (e.clientX - st.startX)));
  const nextSecond = pairSum - nextFirst;
  st.currentWidths = st.startWidths.slice();
  st.currentWidths[i] = nextFirst;
  st.currentWidths[i + 1] = nextSecond;
  st.ths.forEach((th, idx) => {
    th.style.width = ((st.currentWidths[idx] / st.totalWidth) * 100) + '%';
  });
});

document.addEventListener('mouseup', () => {
  if (storyColResizeState || storyRowResizeState) {
    storyResizeJustEnded = true;
    setTimeout(() => { storyResizeJustEnded = false; }, 0);
  }
  if (storyColResizeState) stopStoryColumnResize();
  if (storyRowResizeState) stopStoryRowResize();
});

// 分镜表格：点击任意行选中/取消选中（不阻止行内原有按钮、输入框和预览操作）
document.addEventListener('click', (e) => {
  const row = e.target.closest ? e.target.closest('.storyboard-table tbody tr[data-shot-id]') : null;
  if (!row) return;
  if (e.target.closest('.col-resizer')) return;
  if (storyResizeJustEnded) return;
  if (e.detail > 1) return;
  const shotId = parseInt(row.dataset.shotId, 10);
  if (shotId) toggleStoryRowSelection(shotId);
});
window.addEventListener('blur', () => {
  if (storyColResizeState) stopStoryColumnResize();
  if (storyRowResizeState) stopStoryRowResize();
});

// 处理 select 的 change 事件（分页大小选择）
document.addEventListener('change', async (e) => {
  const target = e.target;
  if (target.matches('.page-size-select')) {
    storyPageSize = parseInt(target.value);
    storyPage = 1;
    selectedStoryShotId = null;
    renderStory();
  }
  if (target.matches('#asset-novel-select')) {
    assetFilterNovelId = target.value ? parseInt(target.value) : null;
    renderAssetGrid();
  }
  if (target.matches('#style-image-file')) {
    const file = target.files && target.files[0];
    const preview = document.getElementById('style-image-preview');
    const hiddenUrl = document.getElementById('style-image-url');
    if (!file) return;
    const previousUrl = hiddenUrl ? hiddenUrl.value : '';
    // 先本地预览，再上传到后端换成本地地址
    if (preview && typeof URL !== 'undefined' && URL.createObjectURL) {
      const objectUrl = URL.createObjectURL(file);
      preview.innerHTML = `<img src="${objectUrl}" alt="画风图片" />`;
    }
    const form = new FormData();
    form.append('file', file);
    styleImageUploadPromise = api('/api/styles/upload-image', { method: 'POST', body: form })
      .then(res => {
        if (!res || !res.imageUrl) throw new Error('上传接口未返回图片地址');
        if (hiddenUrl) hiddenUrl.value = res.imageUrl;
        if (preview) preview.innerHTML = `<img src="${escapeHtml(res.imageUrl)}" alt="画风图片" />`;
        const removeBtn = document.getElementById('style-image-remove');
        if (removeBtn) removeBtn.style.display = '';
        notify('画风图片已上传');
      })
      .catch(err => {
        if (hiddenUrl) hiddenUrl.value = previousUrl;
        if (preview) {
          preview.innerHTML = previousUrl
            ? `<img src="${escapeHtml(previousUrl)}" alt="画风图片" />`
            : '<span class="style-image-empty">暂无图片</span>';
        }
        notify('图片上传失败: ' + err.message);
      })
      .finally(() => { styleImageUploadPromise = null; });
  }
  if (target.matches('.preset-check')) {
    syncPresetCardCheck(target);
    updatePresetSelectedCount();
  }
  if (target.matches('input[name="pim-style"]')) {
    const modal = modalRoot.querySelector('.preset-image-modal');
    if (modal) {
      const promptEl = modalRoot.querySelector('#preset-image-style-prompt');
      const autoPrompt = computeBatchAutoStylePrompt(modal, target.value);
      if (promptEl) promptEl.value = autoPrompt;
      modal._autoStylePrompt = autoPrompt;
    }
  }
});

// ========== 预设列表文字悬停图片预览 ==========
let presetHoverPreviewEl = null;
let presetHoverAnchor = null;
let presetHoverCard = null;

function getPresetHoverPreviewEl() {
  if (!presetHoverPreviewEl) {
    presetHoverPreviewEl = document.createElement('div');
    presetHoverPreviewEl.className = 'preset-hover-preview';
    presetHoverPreviewEl.innerHTML = '<img alt="" />';
    document.body.appendChild(presetHoverPreviewEl);
  }
  return presetHoverPreviewEl;
}

function positionPresetHoverPreview() {
  if (!presetHoverPreviewEl || presetHoverPreviewEl.style.display === 'none') return;
  const rect = (presetHoverAnchor || presetHoverCard)?.getBoundingClientRect();
  if (!rect) return;
  const el = presetHoverPreviewEl;
  const pw = el.offsetWidth || 260;
  const ph = el.offsetHeight || 340;
  let left = rect.right + 14;
  if (left + pw > window.innerWidth - 10) {
    left = Math.max(10, rect.left - pw - 14);
  }
  let top = rect.top - 12;
  if (top + ph > window.innerHeight - 10) {
    top = window.innerHeight - ph - 10;
  }
  if (top < 10) top = 10;
  el.style.left = left + 'px';
  el.style.top = top + 'px';
}

function showPresetHoverPreview(card, anchor) {
  const url = card?.dataset.imageUrl
    || card?.querySelector('.preset-card-thumb')?.getAttribute('src')
    || '';
  if (!url) return;
  const el = getPresetHoverPreviewEl();
  const img = el.querySelector('img');
  if (img.getAttribute('src') !== url) {
    img.onload = () => {
      if (presetHoverCard) positionPresetHoverPreview();
    };
    img.src = url;
  }
  el.style.display = 'block';
  presetHoverCard = card;
  presetHoverAnchor = anchor;
  positionPresetHoverPreview();
}

function hidePresetHoverPreview() {
  if (presetHoverPreviewEl) presetHoverPreviewEl.style.display = 'none';
  presetHoverCard = null;
  presetHoverAnchor = null;
}

document.addEventListener('mouseover', (e) => {
  const main = e.target.closest?.('#preset-panel-body .preset-card-main, .preset-badge[data-image-url]');
  if (!main) return;
  if (main.classList.contains('preset-badge')) {
    showPresetHoverPreview(main, main);
    return;
  }
  const card = main.closest('.preset-card');
  if (!card) return;
  showPresetHoverPreview(card, main);
});

document.addEventListener('mouseout', (e) => {
  const main = e.target.closest?.('#preset-panel-body .preset-card-main, .preset-badge[data-image-url]');
  if (!main) return;
  const to = e.relatedTarget;
  if (to && main.contains(to)) return;
  hidePresetHoverPreview();
});

document.addEventListener('click', hidePresetHoverPreview);
document.addEventListener('scroll', hidePresetHoverPreview, true);

// 分镜表格内编辑：失焦自动保存
let saveTimer = null;
let pendingCellSave = null;

async function persistCellEdit(shotId, field, value) {
  const target = document.querySelector(`.cell-edit[data-shot-id="${shotId}"][data-field="${field}"]`);
  try {
    // 后端 PUT 为局部合并更新，只提交修改字段即可
    const updated = await api(`/api/shots/${shotId}`, {
      method: 'PUT',
      body: JSON.stringify({ [field]: value })
    });
    if (field === 'promptText' && updated) {
      applyPresetHighlightsToRow(shotId, updated.presetHighlights);
    }
    if (target) {
      target.style.borderColor = 'var(--teal)';
      setTimeout(() => { if (target.isConnected) target.style.borderColor = ''; }, 800);
    }
  } catch (err) {
    if (target) {
      target.style.borderColor = '#e74c3c';
      setTimeout(() => { if (target.isConnected) target.style.borderColor = ''; }, 1500);
    }
    notify('保存失败: ' + err.message);
  }
}

async function flushPendingCellSave() {
  if (!pendingCellSave) return;
  clearTimeout(saveTimer);
  const job = pendingCellSave;
  pendingCellSave = null;
  saveTimer = null;
  await persistCellEdit(job.shotId, job.field, job.value);
}

document.addEventListener('input', (e) => {
  const target = e.target;
  if (target.matches('#asset-search')) {
    assetSearchKeyword = target.value || '';
    renderAssetGrid();
    return;
  }
  if (target.matches('.prompt-cell-edit')) {
    refreshPromptHighlight(target);
  }
  if (target.matches('#full-prompt-editor')) {
    refreshPromptHighlight(target, fullPromptHighlightItems);
  }
});

document.addEventListener('scroll', (e) => {
  const target = e.target;
  if (target.matches && target.matches('.prompt-cell-edit, #full-prompt-editor')) {
    syncPromptBackdropScroll(target);
  }
}, true);

document.addEventListener('focusout', (e) => {
  const target = e.target;
  if (target.matches('.cell-edit')) {
    const shotId = target.dataset.shotId;
    const field = target.dataset.field;
    const value = target.value;
    if (!shotId || !field) return;
    // 防抖：300ms 后保存
    clearTimeout(saveTimer);
    pendingCellSave = { shotId, field, value };
    saveTimer = setTimeout(async () => {
      const job = pendingCellSave;
      pendingCellSave = null;
      saveTimer = null;
      if (!job) return;
      await persistCellEdit(job.shotId, job.field, job.value);
    }, 300);
  }
});

document.addEventListener('click', async (e) => {
  const target = e.target.closest('[data-view], [data-action], [data-novel-id], [data-filter-type], [data-close], [data-save], [data-tab]');
  if (!target) return;

  const viewName = target.dataset.view;
  const action = target.dataset.action;
  const novelId = target.dataset.novelId;
  const filterType = target.dataset.filterType;
  const tabName = target.dataset.tab;

  // Tab 切换（最高优先级）
  if (tabName && target.matches('.sp-tab')) {
    activatePresetTab(tabName);
    return;
  }

  // 导航切换
  if (viewName) {
    show(viewName);
    return;
  }

  // 动作处理（优先于 novelId，因为小说卡片同时有 data-action 和 data-novel-id）
  if (action === 'open-novel') {
    if (novelSelectMode) {
      const card = target.closest('.novel-card');
      const cb = card ? card.querySelector('.novel-check') : null;
      if (cb) toggleNovelSelection(card, cb, !cb.checked);
      return;
    }
    // 单击小说卡片 → 打开小说详情编辑（参照设计稿 4.3）
    console.log('点击小说卡片，打开详情:', novelId);
    openNovelDetail(parseInt(novelId));
    return;
  }

  // 小说选择（侧边栏剧本）- 点击小说名称自动跳转到分镜台
  if (novelId && !action) {
    currentNovelId = parseInt(novelId);
    storyPage = 1; // 重置分页
    document.querySelectorAll('.script').forEach(s => s.classList.remove('active'));
    target.classList.add('active');
    // 自动切换到分镜台视图并展示该小说的分镜详情
    show('story');
    return;
  }

  // 资产类型筛选
  if (filterType) {
    document.querySelectorAll('[data-filter-type]').forEach(b => b.classList.remove('active'));
    target.classList.add('active');
    return;
  }

  switch (action) {
    case 'filter-asset-novel': {
      const rawId = target.dataset.novelId;
      assetFilterNovelId = rawId === '' ? null : parseInt(rawId);
      renderAssets();
      break;
    }

    case 'filter-asset-type': {
      assetFilterType = target.dataset.type || 'all';
      document.querySelectorAll('[data-action="filter-asset-type"]').forEach(b => {
        b.classList.toggle('active', b.dataset.type === assetFilterType);
      });
      renderAssetGrid();
      break;
    }

    case 'asset-select-mode': {
      assetSelectMode = !assetSelectMode;
      if (!assetSelectMode) selectedAssetKeys.clear();
      await renderAssets();
      break;
    }

    case 'toggle-asset-select': {
      const novelId = parseInt(target.dataset.novelId);
      const type = String(target.dataset.type || '').toUpperCase();
      const name = target.dataset.name || '';
      if (!novelId || !type) break;
      const key = `${novelId}|${type}|${name}`;
      if (target.checked) selectedAssetKeys.add(key); else selectedAssetKeys.delete(key);
      const card = target.closest('.asset-card');
      if (card) card.classList.toggle('selected', target.checked);
      updateAssetSelectBar();
      break;
    }

    case 'asset-select-all': {
      const visible = getFilteredAssetItems();
      const allSelected = visible.length > 0 && visible.every(a => selectedAssetKeys.has(assetKey(a)));
      visible.forEach(a => {
        if (allSelected) selectedAssetKeys.delete(assetKey(a));
        else selectedAssetKeys.add(assetKey(a));
      });
      renderAssetGrid();
      break;
    }

    case 'open-asset-edit': {
      if (assetSelectMode && target.classList.contains('asset-card')) {
        const key = `${parseInt(target.dataset.novelId)}|${String(target.dataset.type || '').toUpperCase()}|${target.dataset.name || ''}`;
        const cb = target.querySelector('.asset-check');
        const checked = cb ? !cb.checked : !selectedAssetKeys.has(key);
        if (cb) cb.checked = checked;
        if (checked) selectedAssetKeys.add(key); else selectedAssetKeys.delete(key);
        target.classList.toggle('selected', checked);
        updateAssetSelectBar();
        break;
      }
      const item = findAssetItem(target.dataset.novelId, target.dataset.type, target.dataset.name);
      if (!item) { notify('未找到对应资产，请刷新页面'); break; }
      await openPresetEditModal(String(item.type).toLowerCase(), item.name, item.description || '', null, null, { asset: item });
      break;
    }

    case 'delete-asset': {
      const item = findAssetItem(target.dataset.novelId, target.dataset.type, target.dataset.name);
      if (!item) break;
      if (!await showConfirm({
        title: '删除资产？',
        message: `将从《${item.novelTitle || '未命名小说'}》的预设中移除「${item.name}」，此操作不可恢复。`,
        confirmText: '删除'
      })) break;
      try {
        await api(`/api/preset-assets?novelId=${item.novelId}&type=${encodeURIComponent(item.type)}&name=${encodeURIComponent(item.name)}`, { method: 'DELETE' });
        selectedAssetKeys.delete(assetKey(item));
        notify('资产已删除');
        await renderAssets();
      } catch (e) {
        notify('删除失败: ' + e.message);
      }
      break;
    }

    case 'delete-selected-assets': {
      const items = getSelectedAssetItems();
      if (!items.length) { notify('请先勾选要删除的资产'); break; }
      if (!await showConfirm({
        title: `删除选中的 ${items.length} 项资产？`,
        message: '将从各自所属的小说预设中移除，此操作不可恢复。',
        confirmText: '删除'
      })) break;
      let success = 0;
      let failed = 0;
      let firstError = '';
      for (const item of items) {
        try {
          await api(`/api/preset-assets?novelId=${item.novelId}&type=${encodeURIComponent(item.type)}&name=${encodeURIComponent(item.name)}`, { method: 'DELETE' });
          selectedAssetKeys.delete(assetKey(item));
          success++;
        } catch (e) {
          failed++;
          if (!firstError) firstError = e.message;
        }
      }
      notify(`已删除 ${success} 项${failed ? `，失败 ${failed} 项（${firstError}）` : ''}`);
      await renderAssets();
      break;
    }

    case 'asset-batch-image':
      openAssetBatchImageModal();
      break;

    case 'asset-upload-cloud':
      await uploadSelectedAssetsToCloud(target);
      break;

    case 'toggle-novel-select': {
      const card = target.closest('.novel-card');
      toggleNovelSelection(card, target, target.checked);
      break;
    }

    case 'select-novels': {
      novelSelectMode = !novelSelectMode;
      if (!novelSelectMode) selectedNovelIds.clear();
      renderNovels();
      break;
    }

    case 'novel-select-all': {
      const cards = Array.from(document.querySelectorAll('.novel-card'));
      const checks = Array.from(document.querySelectorAll('.novel-check'));
      const allSelected = checks.length > 0 && checks.every(cb => cb.checked);
      cards.forEach(card => {
        const cb = card.querySelector('.novel-check');
        if (cb) toggleNovelSelection(card, cb, !allSelected);
      });
      break;
    }

    case 'delete-selected-novels': {
      if (selectedNovelIds.size === 0) break;
      if (!await showConfirm({
        title: `删除选中的 ${selectedNovelIds.size} 部小说？`,
        message: '这些小说下的所有分镜也会一并删除，此操作不可恢复。',
        confirmText: '删除'
      })) break;
      const ids = Array.from(selectedNovelIds);
      let deleted = 0;
      try {
        for (const id of ids) {
          await api(`/api/novels/${id}`, { method: 'DELETE' });
          deleted++;
          selectedNovelIds.delete(id);
          if (currentNovelId === id) {
            currentNovelId = null;
            stopStoryPolling();
          }
          if (assetFilterNovelId === id) assetFilterNovelId = null;
        }
        await loadNovelList();
        notify(`已删除 ${deleted} 部小说及关联分镜`);
      } catch (e) {
        notify(`已删除 ${deleted} 部，其余删除失败: ` + e.message);
      }
      renderNovels();
      break;
    }

    case 'delete-novel': {
      const nId = parseInt(target.dataset.novelId);
      if (!nId) break;
      if (!await showConfirm({
        title: `删除小说 #${nId}？`,
        message: '该小说下的所有分镜也会一并删除，此操作不可恢复。',
        confirmText: '删除'
      })) break;
      try {
        await api(`/api/novels/${nId}`, { method: 'DELETE' });
        selectedNovelIds.delete(nId);
        if (currentNovelId === nId) {
          currentNovelId = null;
          stopStoryPolling();
        }
        if (assetFilterNovelId === nId) assetFilterNovelId = null;
        await loadNovelList();
        notify('小说及关联分镜已删除');
        renderNovels();
      } catch (e) {
        notify('删除失败: ' + e.message);
      }
      break;
    }

    case 'save-novel-detail': {
      const nId = target.dataset.novelId;
      const newTitle = document.querySelector('#novel-detail-title')?.value || '';
      const newContent = document.querySelector('#novel-detail-content')?.value || '';
      try {
        await api(`/api/novels/${nId}`, {
          method: 'PUT',
          body: JSON.stringify({ title: newTitle, content: newContent })
        });
        notify('小说已保存');
        modalRoot.innerHTML = '';
        loadNovelList();
        renderNovels();
      } catch (e) {
        notify('保存失败: ' + e.message);
      }
      break;
    }

    case 'clean-numbers': {
      const nId = target.dataset.novelId;
      try {
        const updated = await api(`/api/novels/${nId}/clean-numbers`, { method: 'POST' });
        // 更新弹窗内容
        const ta = document.querySelector('#novel-detail-content');
        const titleInput = document.querySelector('#novel-detail-title');
        if (ta) ta.value = updated.content || '';
        if (titleInput) titleInput.value = updated.title || '';
        const hint = document.querySelector('#novel-detail-hint');
        if (hint) hint.textContent = '✓ 已清理行首序号';
        setTimeout(() => { if (hint) hint.textContent = ''; }, 2500);
        notify('序号已清理');
      } catch (e) {
        notify('清理失败: ' + e.message);
      }
      break;
    }

    case 'import-shots': {
      const nId = target.dataset.novelId;
      try {
        const res = await api(`/api/novels/${nId}/import-shots`, { method: 'POST' });
        notify(`已导入 ${res.importedCount} 个分镜`);
        currentNovelId = parseInt(nId);
        storyPage = 1; // 重置分页
        modalRoot.innerHTML = '';
        currentView = 'story';
        show('story');
      } catch (e) {
        notify('导入失败: ' + e.message);
      }
      break;
    }

    case 'new-script':
      openModal('新建剧本', `
        <div class="form-grid">
          <div class="field full"><label>名称</label><input id="novel-title" placeholder="请输入名称" /></div>
          <div class="field full"><label>内容描述</label><textarea id="novel-content" placeholder="请输入内容"></textarea></div>
        </div>`);
      break;

    case 'add':
      if (currentView === 'novels') {
        openModal('创建小说', `
          <div class="form-grid">
            <div class="field full"><label>标题</label><input id="novel-title" placeholder="请输入标题" /></div>
            <div class="field full"><label>内容</label><textarea id="novel-content" placeholder="请输入内容"></textarea></div>
            <div class="field"><label>来源</label><input id="novel-source" placeholder="如：知乎" /></div>
            <div class="field"><label>VIP</label><select id="novel-vip"><option value="false">否</option><option value="true">是</option></select></div>
          </div>`);
      } else if (currentView === 'prompts') {
        await loadPromptCategories();
        destroyPromptEditor();
        // 如果当前筛选了某个分类（非"全部"），则预选该分类
        const defaultCategory = promptCategoryFilter !== '全部' ? promptCategoryFilter : '';
        openModal('添加提示词', `
          <div class="form-grid">
            <div class="field full"><label>标题</label><input id="prompt-title" placeholder="请输入标题" /></div>
            <div class="field"><label>分类</label><select id="prompt-category">
              ${renderCategoryOptions(defaultCategory)}
            </select></div>
            <div class="field full">
              <label>内容 <small style="color:#888">（支持 Markdown 语法，点击右上角图标切换预览）</small></label>
              <textarea id="prompt-content" class="prompt-edit-content" placeholder="请输入内容"></textarea>
            </div>
            <div class="field full"><small class="prompt-template-hint">分类为「推理模板」时，内容必须同时包含 ## system 和 ## user 两段。</small></div>
          </div>`);
        initPromptEditor();
      } else if (currentView === 'styles') {
        await openStyleModal();
      } else if (currentView === 'assets') {
        if (!assetNovelsCache.length) {
          notify('请先创建小说，资产需要绑定到小说预设');
          break;
        }
        const novelOptions = assetNovelsCache.map(n =>
          `<option value="${n.id}" ${assetFilterNovelId === n.id ? 'selected' : ''}>${escapeHtml(n.title || `未命名 #${n.id}`)}</option>`
        ).join('');
        const defaultType = assetFilterType === 'all' ? 'CHARACTER' : assetFilterType;
        openModal('创建资产', `
          <div class="form-grid">
            <div class="field"><label>所属小说 *</label><select id="asset-novel">${novelOptions}</select></div>
            <div class="field"><label>类型</label><select id="asset-type">
              <option value="CHARACTER" ${defaultType === 'CHARACTER' ? 'selected' : ''}>角色</option>
              <option value="SCENE" ${defaultType === 'SCENE' ? 'selected' : ''}>场景</option>
              <option value="PROP" ${defaultType === 'PROP' ? 'selected' : ''}>道具</option>
            </select></div>
            <div class="field full"><label>名称 *</label><input id="asset-name" placeholder="请输入资产名称" /></div>
            <div class="field full"><label>描述</label><textarea id="asset-desc" placeholder="请输入角色/场景/道具描述"></textarea></div>
          </div>`);
      } else if (currentView === 'accounts') {
        openModal('添加账号', `
          <div class="form-grid">
            <div class="field"><label>显示名称</label><input id="acc-display" placeholder="模型别名" /></div>
            <div class="field"><label>技术标准</label><select id="acc-protocol"><option>openai</option><option>gemini</option><option>anthropic</option><option>custom</option></select></div>
            <div class="field full"><label>API 地址</label><input id="acc-url" placeholder="https://api.example.com/v1" /></div>
            <div class="field"><label>ApiKey</label><input id="acc-key" type="password" placeholder="请求凭证" /></div>
            <div class="field"><label>模型编号</label><input id="acc-model" placeholder="model-id" /></div>
            <div class="field"><label>能力</label><select id="acc-cap" multiple><option value="TEXT">文本推理</option><option value="IMAGE">图片生成</option></select></div>
          </div>`);
      }
      break;

    case 'style-add':
      await openStyleModal();
      break;

    case 'edit-style': {
      const styleId = target.dataset.styleId;
      if (styleId) await openStyleModal(parseInt(styleId));
      break;
    }

    case 'remove-style-image': {
      const hiddenUrl = document.getElementById('style-image-url');
      const preview = document.getElementById('style-image-preview');
      const fileInput = document.getElementById('style-image-file');
      if (hiddenUrl) hiddenUrl.value = '';
      if (fileInput) fileInput.value = '';
      if (preview) preview.innerHTML = '<span class="style-image-empty">暂无图片</span>';
      const removeBtn = document.getElementById('style-image-remove');
      if (removeBtn) removeBtn.style.display = 'none';
      notify('已移除画风图片，保存后生效');
      break;
    }

    case 'delete-style': {
      const styleId = parseInt(target.dataset.styleId);
      if (!styleId) break;
      if (!await showConfirm({
        title: '删除画风？',
        message: `画风 #${styleId} 删除后不可恢复。`,
        confirmText: '删除'
      })) break;
      try {
        await api(`/api/styles/${styleId}`, { method: 'DELETE' });
        notify('画风已删除');
        await renderStyles();
      } catch (e) {
        notify('删除失败: ' + e.message);
      }
      break;
    }

    case 'account-settings':
    case 'custom-line':
      openModal(action === 'custom-line' ? '管理自定义线路' : '密钥与设置', `
        <div class="form-grid">
          <div class="field"><label>技术标准</label><select><option>openai 协议</option><option>gemini 协议</option><option>anthropic 协议</option><option>自定义探测</option></select></div>
          <div class="field"><label>能力</label><select><option>文本推理</option><option>图片生成</option></select></div>
          <div class="field full"><label>API 地址</label><input placeholder="https://api.example.com/v1" /></div>
          <div class="field"><label>ApiKey</label><input type="password" placeholder="请求凭证" /></div>
          <div class="field"><label>模型编号</label><input placeholder="model-id" /></div>
          <div class="field full"><label>显示名称</label><input placeholder="模型别名" /></div>
        </div>`);
      break;

    case 'copy':
      const content = decodeURIComponent(target.dataset.content || '');
      navigator.clipboard?.writeText(content);
      notify('提示词已复制');
      break;

    case 'filter-prompt-category':
      promptCategoryFilter = target.dataset.category || '全部';
      await renderPrompts();
      break;

    case 'edit-prompt': {
      const promptId = target.dataset.promptId;
      if (promptId) await openPromptEditModal(parseInt(promptId));
      break;
    }

    case 'delete-prompt': {
      const promptId = parseInt(target.dataset.promptId);
      if (!promptId) break;
      if (!await showConfirm({
        title: '删除提示词？',
        message: `提示词 #${promptId} 删除后不可恢复。`,
        confirmText: '删除'
      })) break;
      try {
        await api(`/api/prompts/${promptId}`, { method: 'DELETE' });
        notify('提示词已删除');
        await renderPrompts();
      } catch (e) {
        notify('删除失败: ' + e.message);
      }
      break;
    }

    case 'toggle-account':
      const accId = target.dataset.id;
      try {
        await api(`/api/accounts/${accId}/toggle`, { method: 'POST' });
        renderAccounts();
      } catch (e) {
        notify('操作失败');
      }
      break;

    case 'open-image-preview': {
      const shotId = target.dataset.shotId;
      const imageUrl = target.dataset.imageUrl || '';
      if (shotId) await openShotImagePreview(shotId, imageUrl);
      break;
    }

    case 'close-image-preview':
      closeImagePreview();
      break;

    case 'image-preview-prev':
      stepImagePreview(-1);
      break;

    case 'image-preview-next':
      stepImagePreview(1);
      break;

    case 'image-preview-set-main':
      await setImagePreviewMain();
      break;

    case 'select-main-image': {
      const shotId = target.dataset.shotId;
      const imageUrl = target.dataset.imageUrl;
      if (!shotId || !imageUrl) break;
      try {
        await api(`/api/shots/${shotId}/select-main-image?imageUrl=${encodeURIComponent(imageUrl)}`, { method: 'POST' });
        notify('已设为主图');
        renderStory();
      } catch (e) {
        notify('设置失败: ' + e.message);
      }
      break;
    }

    case 'infer-shot': {
      const shotId = target.dataset.shotId;
      if (!shotId) break;
      await openInferTemplateModal(shotId);
      break;
    }

    case 'submit-single-infer': {
      const shotId = target.dataset.shotId;
      if (!shotId) break;
      const templateId = document.querySelector('#infer-template-select')?.value || '';
      try {
        const query = templateId ? `?templateId=${encodeURIComponent(templateId)}` : '';
        const res = await api(`/api/shots/${shotId}/infer${query}`, { method: 'POST' });
        notify(res && res.submittedCount > 0 ? '已提交推理任务' : '该分镜当前不可推理');
        modalRoot.innerHTML = '';
        renderStory();
      } catch (e) {
        notify('提交失败: ' + (e.message || '未知错误'));
      }
      break;
    }

    case 'generate-shot': {
      const shotId = target.dataset.shotId;
      if (!shotId || target.disabled) break;
      // 点击后立即禁用，防止连续点击重复提交抽卡请求
      target.disabled = true;
      const originalText = target.textContent;
      target.textContent = '提交中...';
      try {
        const res = await api(`/api/shots/${shotId}/generate`, { method: 'POST' });
        const warnings = (res && res.warnings) || [];
        if (res && res.submittedCount > 0) {
          notify(warnings.length ? `已提交生图任务；${warnings.join('；')}` : '已提交生图任务');
        } else {
          notify('该分镜当前不可生图');
        }
        await renderStory();
      } catch (e) {
        if (target.isConnected) {
          target.disabled = false;
          target.textContent = originalText;
        }
        notify('提交失败: ' + (e.message || '未知错误'));
      }
      break;
    }

    case 'toggle-preset-highlight': {
      const shotId = target.dataset.shotId;
      const type = target.dataset.type;
      const name = target.dataset.name;
      if (!shotId || !type || !name) break;
      try {
        const shot = await api(`/api/shots/${shotId}`);
        const highlights = Array.isArray(shot.presetHighlights) ? shot.presetHighlights.slice() : [];
        const key = `${type}:${String(name).trim()}`;
        const idx = highlights.findIndex(h => h && `${h.type}:${String(h.name || '').trim()}` === key);
        if (idx >= 0) highlights.splice(idx, 1); else highlights.push({ type, name });
        await api(`/api/shots/${shotId}/preset-highlights`, {
          method: 'PUT',
          body: JSON.stringify({ highlights })
        });
        await renderStory();
      } catch (e) {
        notify('更新高亮失败: ' + e.message);
      }
      break;
    }

    case 'change-page-size': {
      const select = target.closest('.page-size-select');
      if (select) {
        storyPageSize = parseInt(select.value);
        storyPage = 1; // 重置到第一页
        selectedStoryShotId = null;
        renderStory();
      }
      break;
    }

    case 'first-page':
      if (storyPage > 1) {
        storyPage = 1;
        selectedStoryShotId = null;
        renderStory();
      }
      break;

    case 'prev-page':
      if (storyPage > 1) {
        storyPage--;
        selectedStoryShotId = null;
        renderStory();
      }
      break;

    case 'next-page': {
      const totalPages = storyPageSize > 0 ? Math.ceil(storyTotal / storyPageSize) : 1;
      if (storyPage < totalPages) {
        storyPage++;
        selectedStoryShotId = null;
        renderStory();
      }
      break;
    }

    case 'last-page': {
      const totalPages = storyPageSize > 0 ? Math.ceil(storyTotal / storyPageSize) : 1;
      if (storyPage < totalPages) {
        storyPage = totalPages;
        selectedStoryShotId = null;
        renderStory();
      }
      break;
    }

    case 'open-preset-panel':
      openPresetPanel();
      break;

    case 'close-preset-panel':
      closePresetPanel();
      break;

    case 'switch-preset-tab': {
      const tab = target.dataset.tab;
      if (!tab) break;
      activatePresetTab(tab);
      break;
    }

    case 'preset-settings':
      openPresetPanel();
      break;

    case 'comic-settings':
      openComicSettings();
      break;

    case 'insert-shot-before':
      openInsertShotModal('BEFORE');
      break;

    case 'insert-shot-after':
      openInsertShotModal('AFTER');
      break;

    case 'confirm-insert-shot': {
      const anchorId = target.dataset.anchorId;
      const position = target.dataset.position;
      const textarea = document.querySelector('#insert-shot-original-text');
      const originalText = textarea ? textarea.value : '';
      if (!anchorId || !position) break;
      if (!originalText.trim()) {
        notify('请输入画面内容');
        if (textarea) textarea.focus();
        break;
      }
      if (target.disabled) break;
      target.disabled = true;
      const originalLabel = target.textContent;
      target.textContent = '插入中...';
      try {
        const inserted = await api(`/api/shots/${anchorId}/insert`, {
          method: 'POST',
          body: JSON.stringify({ position, originalText })
        });
        modalRoot.innerHTML = '';
        selectedStoryShotId = inserted.id;
        storySelectionNovelId = currentNovelId;
        if (storyPageSize > 0) {
          storyPage = Math.max(1, Math.ceil(inserted.sequence / storyPageSize));
        } else {
          storyPage = 1;
        }
        await renderStory();
        const newRow = document.querySelector(`.storyboard-table tbody tr[data-shot-id="${inserted.id}"]`);
        if (newRow) newRow.scrollIntoView({ block: 'nearest' });
        notify('已插入分镜');
      } catch (e) {
        if (target.isConnected) {
          target.disabled = false;
          target.textContent = originalLabel;
        }
        notify('插入失败: ' + (e.message || '未知错误'));
      }
      break;
    }

    case 'batch-infer':
      await openBatchScopeModal('infer');
      break;

    case 'batch-generate':
      await openBatchScopeModal('generate');
      break;

    case 'export-comic':
      await exportComic(target);
      break;

    case 'batch-scope': {
      const scope = target.dataset.scope;
      const type = target.dataset.type;
      const templateId = type === 'infer' ? (document.querySelector('#batch-infer-template')?.value || '') : '';
      modalRoot.innerHTML = '';
      try {
        let params = (scope === 'all' || storyPageSize <= 0)
          ? `novelId=${currentNovelId}&scope=all`
          : `novelId=${currentNovelId}&scope=page&page=${storyPage}&size=${storyPageSize}`;
        if (templateId) params += `&templateId=${encodeURIComponent(templateId)}`;
        const endpoint = type === 'infer' ? '/api/shots/batch-infer' : '/api/shots/batch-generate';
        const res = await api(`${endpoint}?${params}`, { method: 'POST' });
        const count = res && typeof res.submittedCount === 'number' ? res.submittedCount : 0;
        const warnings = (res && res.warnings) || [];
        if (count > 0) {
          notify(warnings.length ? `已提交 ${count} 条；${warnings.join('；')}` : `已提交 ${count} 条`);
        } else if (warnings.length) {
          notify(warnings.join('；'));
        } else {
          notify('当前没有可处理的分镜');
        }
        renderStory();
      } catch (e) {
        notify('操作失败: ' + e.message);
      }
      break;
    }

    case 'save-preset': {
      try {
        await api('/api/presets', {
          method: 'POST',
          body: JSON.stringify(collectPresetPayload())
        });
        notify('预设已保存');
        closePresetPanel();
        renderStory();
      } catch (e) {
        notify('保存失败: ' + e.message);
      }
      break;
    }

    case 'save-comic-settings': {
      try {
        const body = {
          novelId: currentNovelId,
          textModelId: document.querySelector('#comic-text-model')?.value || null,
          imageModelId: document.querySelector('#comic-image-model')?.value || null,
          artStyleId: document.querySelector('#comic-art-style')?.value || null,
          prefixPrompt: document.querySelector('#comic-prefix')?.value || null,
          suffixPrompt: document.querySelector('#comic-suffix')?.value || null,
          aspectRatio: document.querySelector('#comic-aspect-ratio')?.value || '9:16',
          inferencePromptTemplateId: document.querySelector('#comic-prompt-template')?.value
            ? parseInt(document.querySelector('#comic-prompt-template').value)
            : null
        };
        await api('/api/comic-settings', { method: 'POST', body: JSON.stringify(body) });
        notify('漫画设置已保存');
        modalRoot.innerHTML = '';
      } catch (e) {
        notify('保存失败: ' + e.message);
      }
      break;
    }

    case 'infer-plot-summary': {
      if (!currentNovelId) { notify('请先选择小说'); break; }
      const btn = target;
      const originalLabel = btn.textContent;
      btn.disabled = true;
      btn.textContent = '推理中...';
      try {
        // 先保存当前提示词模板与预设内容，确保本次推理使用最新配置
        await api('/api/presets', {
          method: 'POST',
          body: JSON.stringify(collectPresetPayload())
        });
        const res = await api(`/api/presets/infer-plot-summary?novelId=${currentNovelId}`, { method: 'POST' });
        const textarea = document.querySelector('#preset-plot-summary');
        if (textarea) textarea.value = res.plotSummary || '';
        notify('剧情梗概已生成，请点击「保存预设」');
      } catch (e) {
        notify('推理失败: ' + e.message);
      } finally {
        btn.disabled = false;
        btn.textContent = originalLabel;
      }
      break;
    }

    case 'preset-batch-image':
      await openPresetBatchImageModal();
      break;

    case 'run-preset-batch-image':
      await runPresetBatchImageGeneration(target);
      break;

    case 'preset-upload-cloud':
      await uploadPresetImagesToCloud(target);
      break;

    case 'smart-character':
    case 'smart-scene':
    case 'smart-prop': {
      const type = action.replace('smart-', '');
      if (!currentNovelId) { notify('请先选择小说'); return; }
      // 弹出模板选择弹窗
      await openSmartTemplateModal(type);
      break;
    }

    case 'execute-smart-inference': {
      const type = target.dataset.type;
      const templateId = document.querySelector('#smart-template-select')?.value;
      if (type && templateId) {
        await executeSmartInference(type, parseInt(templateId));
      }
      break;
    }

    case 'preset-select-all': {
      const panel = document.getElementById('preset-panel-body');
      if (!panel) break;
      panel.querySelectorAll('.preset-check').forEach(b => { b.checked = true; });
      updatePresetSelectedCount();
      break;
    }

    case 'preset-batch-delete': {
      const panel = document.getElementById('preset-panel-body');
      if (!panel) break;
      // 从各个原始分组（角色/场景/道具）中收集要删除的卡片
      ['characters', 'scenes', 'props'].forEach(sectionId => {
        const section = document.getElementById(`preset-${sectionId}`);
        if (!section) return;
        const toRemove = [];
        section.querySelectorAll('.preset-card').forEach(c => {
          if (c.querySelector('.preset-check:checked')) toRemove.push(c);
        });
        toRemove.forEach(c => c.remove());
      });
      refreshAllPresetList();
      updatePresetSelectedCount();
      notify('已删除所选预设');
      // 自动保存
      await autoSavePresets();
      break;
    }

    case 'remove-preset-item': {
      const type = target.dataset.type;
      const name = target.dataset.name;
      // 从原始分组（角色/场景/道具）中删除，再同步"全部"列表
      const list = document.querySelector(`#preset-${type}s`);
      if (list) {
        list.querySelectorAll('.preset-card').forEach(el => {
          const titleDiv = el.querySelector('.preset-card-title');
          if (titleDiv && titleDiv.textContent === name) el.remove();
        });
      }
      refreshAllPresetList();
      updatePresetSelectedCount();
      notify(`已删除 ${type === 'character' ? '角色' : type === 'scene' ? '场景' : '道具'}: ${name}`);
      // 自动保存
      await autoSavePresets();
      break;
    }

    case 'add-preset-item': {
      const type = target.dataset.type;
      const list = document.querySelector(`#preset-${type}s`);
      if (!list) break;
      // 打开弹窗新建预设，传入 null 表示新建模式
      openPresetEditModal(type, '', '', null, list);
      break;
    }

    case 'edit-preset-item': {
      const card = target.closest('.preset-card');
      if (!card) break;
      const type = card.dataset.type || target.dataset.type;
      // Read current values from the card
      const titleDiv = card.querySelector('.preset-card-title');
      const descDiv = card.querySelector('.preset-card-desc');
      const name = titleDiv?.textContent || target.dataset.name || '';
      const desc = descDiv?.textContent || target.dataset.desc || '';
      openPresetEditModal(type, name, desc, card);
      break;
    }

    case 'save-preset-edit': {
      const modal = modalRoot.querySelector('.preset-edit-modal');
      if (!modal) break;
      const cardEl = modal._editingCard;
      const targetList = modal._targetList;
      const presetType = modal._presetType || (cardEl ? cardEl.dataset.type : 'character');
      const oldName = modal.dataset.originalName || '';
      const newName = modal.querySelector('#preset-edit-name')?.value?.trim() || '';
      const rawDesc = modal.querySelector('#preset-edit-desc')?.value?.trim() || '';
      // 合并类型专属字段到描述中
      const newDesc = mergeTypeSpecificDesc(presetType, rawDesc, modal);
      if (!newName) { notify('请输入名称'); break; }

      const assetCtx = modal._assetContext;
      if (assetCtx) {
        try {
          await api('/api/preset-assets', {
            method: 'PUT',
            body: JSON.stringify({
              novelId: assetCtx.novelId,
              type: String(presetType || assetCtx.type || '').toUpperCase(),
              originalName: oldName || assetCtx.name,
              name: newName,
              description: newDesc,
              imageUrl: modal._generatedImageUrl || '',
              imageUrls: modal._imageUrls || []
            })
          });
          modalRoot.innerHTML = '';
          notify('资产已保存');
          await renderAssets();
        } catch (e) {
          notify('保存失败: ' + e.message);
        }
        break;
      }

      if (cardEl) {
        // 编辑模式：更新现有卡片
        const type = cardEl.dataset.type;
        // Find all cards with the old name in both individual sections and "all" tab
        const allCards = document.querySelectorAll(`.preset-card[data-type="${type}"]`);
        allCards.forEach(card => {
          const titleDiv = card.querySelector('.preset-card-title');
          const descDiv = card.querySelector('.preset-card-desc');
          if (titleDiv && (titleDiv.textContent === oldName || card === cardEl)) {
            titleDiv.textContent = newName;
            if (descDiv) descDiv.textContent = newDesc || '暂无描述';
            // Update edit button data attributes
            const editBtn = card.querySelector('[data-action="edit-preset-item"]');
            if (editBtn) {
              editBtn.dataset.name = newName;
              editBtn.dataset.desc = newDesc;
            }
            // Update delete button data attributes
            const delBtn = card.querySelector('[data-action="remove-preset-item"]');
            if (delBtn) delBtn.dataset.name = newName;
          }
        });
      } else if (targetList) {
        // 新建模式：创建新卡片并插入列表
        const type = targetList.id.replace('preset-', '').replace(/s$/, ''); // 从 id 提取类型
        const newCard = document.createElement('div');
        newCard.className = 'preset-card';
        newCard.dataset.type = type;
        const generatedImageUrl = modal._generatedImageUrl || '';
        const generatedImageUrls = modal._imageUrls || (generatedImageUrl ? [generatedImageUrl] : []);
        newCard.dataset.imageUrl = generatedImageUrl;
        newCard.dataset.imageUrls = JSON.stringify(generatedImageUrls);
        newCard.innerHTML = `<input type="checkbox" class="preset-check" onchange="updatePresetSelectedCount()" />
          ${generatedImageUrl ? `<img class="preset-card-thumb" src="${escapeHtml(generatedImageUrl)}" alt="" title="共 ${generatedImageUrls.length} 张图，编辑可切换" />` : ''}
          <div class="preset-card-main">
            <div class="preset-card-title">${escapeHtml(newName)}</div>
            <div class="preset-card-desc">${escapeHtml(newDesc || '暂无描述')}</div>
          </div>
          <div class="preset-card-actions">
            <button class="preset-act-add">添加</button>
            <button class="preset-act-edit" data-action="edit-preset-item" data-type="${type}" data-name="${escapeHtml(newName)}" data-desc="${escapeHtml(newDesc)}">编辑</button>
            <button class="preset-act-del" data-action="remove-preset-item" data-type="${type}" data-name="${escapeHtml(newName)}">删除</button>
          </div>`;
        targetList.prepend(newCard);

        // 清除空状态提示
        const emptyEl = targetList.querySelector('.sp-empty');
        if (emptyEl) emptyEl.remove();
      }

      refreshAllPresetList();
      modalRoot.innerHTML = '';
      notify(cardEl ? '预设已保存' : '预设已添加');
      break;
    }

    case 'cancel-preset-edit':
      modalRoot.innerHTML = '';
      break;

    case 'preset-image-prev': {
      const modal = modalRoot.querySelector('.preset-edit-modal');
      if (!modal) break;
      await switchPresetImageStep(modal, -1);
      break;
    }

    case 'preset-image-next': {
      const modal = modalRoot.querySelector('.preset-edit-modal');
      if (!modal) break;
      await switchPresetImageStep(modal, 1);
      break;
    }

    case 'select-preset-image': {
      const modal = modalRoot.querySelector('.preset-edit-modal');
      if (!modal) break;
      const imageUrl = target.dataset.url || '';
      if (!imageUrl) break;
      const type = modal._presetType || 'character';
      const matchName = modal.dataset.originalName
        || modal.querySelector('#preset-edit-name')?.value?.trim() || '';
      const targetNovelId = modal._assetContext?.novelId || currentNovelId;
      try {
        const res = await api('/api/presets/select-image', {
          method: 'POST',
          body: JSON.stringify({
            novelId: targetNovelId,
            type: type.toUpperCase(),
            name: matchName,
            imageUrl
          })
        });
        modal._generatedImageUrl = res.imageUrl || imageUrl;
        if (res.imageUrls && res.imageUrls.length) modal._imageUrls = res.imageUrls;
        renderPresetEditPreview(modal);
        if (modal._assetContext) {
          modal._assetContext.imageUrl = modal._generatedImageUrl;
          modal._assetContext.imageUrls = modal._imageUrls;
          await renderAssets();
        } else {
          updatePresetCardImageByName(type, matchName, modal._generatedImageUrl, modal._imageUrls);
        }
        notify('已设为主图');
      } catch (e) {
        notify('切换主图失败: ' + e.message);
      }
      break;
    }

    case 'generate-preset-image': {
      const modal = modalRoot.querySelector('.preset-edit-modal');
      if (!modal) break;
      const type = modal._presetType || 'character';
      const name = modal.querySelector('#preset-edit-name')?.value?.trim() || '';
      const desc = modal.querySelector('#preset-edit-desc')?.value?.trim() || '';
      const styleId = modal.querySelector('#preset-edit-style')?.value || '';
      const aspectRatio = modal.querySelector('#preset-edit-ratio')?.value || '9:16';
      const customPrompt = modal.querySelector('#preset-edit-prompt')?.value?.trim() || '';
      if (!name) { notify('请先输入名称'); break; }

      const preview = modal.querySelector('.preset-edit-image-preview');
      const btn = modal.querySelector('.preset-edit-generate-btn');
      if (!preview || !btn) break;

      // Show loading state
      btn.disabled = true;
      btn.textContent = '生成中...';

      // 移除旧的 loading / 图片 / 占位提示
      preview.querySelectorAll('.preset-edit-loading, img, .preset-edit-image-empty').forEach(el => el.remove());
      const loadingEl = document.createElement('div');
      loadingEl.className = 'preset-edit-loading';
      loadingEl.innerHTML = '<div class="preset-edit-spinner"></div><div>正在生成图片...</div>';
      preview.appendChild(loadingEl);

      try {
        const prompt = buildPresetPrompt(type, name, desc, modal, customPrompt);

        // 选择生图模型：优先使用漫画设置中的模型，否则取第一个可用模型
        const targetNovelId = modal._assetContext?.novelId || currentNovelId;
        let setting = {};
        try { setting = await api(`/api/comic-settings?novelId=${targetNovelId}`); } catch (e) {}
        let models = [];
        try { models = await api('/api/gateway/models?capability=IMAGE_GEN'); } catch (e) {}
        if (!models || !models.length) {
          throw new Error('暂无可用生图模型，请先检查网关模型配置');
        }
        const modelId = models.some(m => m.id === setting.imageModelId)
          ? setting.imageModelId
          : models[0].id;

        // 编辑模式下用原名称匹配已保存的预设，避免改名后回写失败
        const matchName = modal.dataset.originalName || name;
        const res = await api('/api/presets/generate-image', {
          method: 'POST',
          body: JSON.stringify({
            novelId: targetNovelId,
            type: type.toUpperCase(),
            name: matchName,
            description: prompt.promptText,
            imageModelId: modelId,
            aspectRatio,
            styleId: styleId ? parseInt(styleId) : null,
            stylePrompt: ''
          })
        });

        loadingEl.remove();
        modal._generatedImageUrl = res.imageUrl;
        modal._imageUrls = res.imageUrls && res.imageUrls.length
          ? res.imageUrls
          : (modal._imageUrls || []).concat(res.imageUrl);
        renderPresetEditPreview(modal);

        if (modal._assetContext) {
          modal._assetContext.imageUrl = modal._generatedImageUrl;
          modal._assetContext.imageUrls = modal._imageUrls;
          await renderAssets();
        } else {
          // 回写卡片缩略图、主图与全部候选图
          updatePresetCardImageByName(type, matchName, res.imageUrl, modal._imageUrls);
        }
        notify('图片已生成，已自动设为主图');
      } catch (e) {
        loadingEl.remove();
        if (!preview.querySelector('img')) {
          const empty = document.createElement('div');
          empty.className = 'preset-edit-image-empty';
          empty.textContent = '生成失败，请重试';
          preview.appendChild(empty);
        }
        notify('生成失败: ' + e.message);
      } finally {
        btn.disabled = false;
        btn.textContent = '生成图片';
      }
      break;
    }

    case 'open-prompt-modal': {
      const shotId = target.dataset.shotId;
      if (shotId) openPromptModal(shotId);
      break;
    }

    case 'close-prompt-modal':
      await closePromptModal();
      break;

    case 'copy-prompt-modal':
      await copyFullPrompt();
      break;

    case 'edit-shot': {
      const shotId = target.dataset.shotId;
      if (shotId) openEditShot(parseInt(shotId));
      break;
    }

    case 'delete-shot': {
      const shotId = target.dataset.shotId;
      if (shotId) deleteShot(parseInt(shotId));
      break;
    }

    case 'save-shot-edit': {
      const shotId = target.dataset.shotId;
      const originalText = document.querySelector('#shot-original-text')?.value || '';
      const sceneDescription = document.querySelector('#shot-scene-desc')?.value || '';
      const promptText = document.querySelector('#shot-prompt')?.value || '';
      const tagsRaw = document.querySelector('#shot-tags')?.value || '';
      const tags = tagsRaw.split(/[,，、]/).map(s => s.trim()).filter(Boolean);
      try {
        const shot = await api(`/api/shots/${shotId}`);
        await api(`/api/shots/${shotId}`, {
          method: 'PUT',
          body: JSON.stringify({
            novelId: shot.novelId,
            sequence: shot.sequence,
            originalText,
            sceneDescription,
            promptText,
            tags,
            state: shot.state
          })
        });
        notify('分镜已保存');
        modalRoot.innerHTML = '';
        renderStory();
      } catch (e) {
        notify('保存失败: ' + e.message);
      }
      break;
    }

    case 'one-click-character':
      notify('一键形象功能需要配置账号池，待实现');
      break;

    case 'batch':
    case 'image':
    case 'rewrite':
    case 'export':
    case 'select':
      notify({
        batch: '已加入批处理队列',
        image: '已提交图片推导任务',
        rewrite: '已生成改写结果',
        export: '操作已完成',
        select: '已进入选择模式'
      }[action] || '已执行');
      break;

    case 'open-novel':
      // 已在前置分支处理
      break;
  }

  // 关闭弹窗
  if (target.matches('[data-close]')) {
    destroyPromptEditor();
    destroyStyleEditor();
    modalRoot.innerHTML = '';
  }

  // 保存弹窗
  if (target.matches('[data-save]')) {
    await handleSave();
  }
});

// ========== 保存处理 ==========
async function handleSave() {
  try {
    if (currentView === 'novels' || document.querySelector('#novel-title')) {
      const title = document.querySelector('#novel-title')?.value;
      const content = document.querySelector('#novel-content')?.value;
      const source = document.querySelector('#novel-source')?.value || '';
      const vip = document.querySelector('#novel-vip')?.value === 'true';

      if (title) {
        await api('/api/novels', {
          method: 'POST',
          body: JSON.stringify({ title, content, source, vip, status: 'active' })
        });
        notify('小说已创建');
        modalRoot.innerHTML = '';
        loadNovelList();
        renderNovels();
        return;
      }
    }

    if (document.querySelector('#prompt-title')) {
      const title = document.querySelector('#prompt-title').value;
      const category = document.querySelector('#prompt-category')?.value || '其他';
      // 从 EasyMDE 实例获取内容，如果实例不存在则从 textarea 获取
      const content = promptEditor ? promptEditor.value() : (document.querySelector('#prompt-content')?.value || '');
      const promptId = document.querySelector('#prompt-id')?.value || '';

      if (!title) {
        notify('请输入提示词标题');
        return;
      }
      try {
        const payload = { title, category, content };
        if (promptId) {
          await api(`/api/prompts/${promptId}`, { method: 'PUT', body: JSON.stringify(payload) });
          notify('提示词已保存');
        } else {
          await api('/api/prompts', { method: 'POST', body: JSON.stringify(payload) });
          notify('提示词已创建');
        }
        destroyPromptEditor();
        modalRoot.innerHTML = '';
        renderPrompts();
      } catch (e) {
        notify('保存失败: ' + e.message);
      }
      return;
    }

    if (document.querySelector('#style-name')) {
      if (styleImageUploadPromise) {
        await styleImageUploadPromise;
      }
      const name = document.querySelector('#style-name').value.trim();
      const description = styleEditor ? styleEditor.value()
        : (document.querySelector('#style-desc')?.value || '');
      const sceneDescription = styleSceneEditor ? styleSceneEditor.value()
        : (document.querySelector('#style-scene-desc')?.value || '');
      const styleId = document.querySelector('#style-id')?.value || '';
      const imageUrl = document.querySelector('#style-image-url')?.value || '';

      if (!name) {
        notify('请输入画风名称');
        return;
      }
      try {
        if (styleId) {
          await api(`/api/styles/${styleId}`, {
            method: 'PUT',
            body: JSON.stringify({ name, description, sceneDescription, imageUrl })
          });
          notify('画风已保存');
        } else {
          await api('/api/styles', {
            method: 'POST',
            body: JSON.stringify({ name, description, sceneDescription, imageUrl })
          });
          notify('画风已创建');
        }
        destroyStyleEditor();
        modalRoot.innerHTML = '';
        renderStyles();
      } catch (e) {
        notify('保存失败: ' + e.message);
      }
      return;
    }

    if (document.querySelector('#asset-name')) {
      const name = (document.querySelector('#asset-name').value || '').trim();
      const type = document.querySelector('#asset-type')?.value || 'CHARACTER';
      const description = (document.querySelector('#asset-desc')?.value || '').trim();
      const bindNovelId = parseInt(document.querySelector('#asset-novel')?.value || '');
      if (!bindNovelId) { notify('请选择所属小说'); return; }
      if (!name) { notify('请输入资产名称'); return; }
      await api('/api/preset-assets', {
        method: 'POST',
        body: JSON.stringify({ novelId: bindNovelId, name, type, description, imageUrl: '' })
      });
      notify('资产已创建并写入小说预设');
      modalRoot.innerHTML = '';
      await renderAssets();
      return;
    }

    if (document.querySelector('#acc-display')) {
      const displayName = document.querySelector('#acc-display').value;
      const protocol = document.querySelector('#acc-protocol')?.value || 'openai';
      const apiUrl = document.querySelector('#acc-url')?.value || '';
      const apiKey = document.querySelector('#acc-key')?.value || '';
      const modelId = document.querySelector('#acc-model')?.value || '';

      if (displayName) {
        await api('/api/accounts', {
          method: 'POST',
          body: JSON.stringify({
            name: displayName,
            protocol,
            apiUrl,
            apiKey,
            modelId,
            displayName,
            capabilities: ['TEXT'],
            enabled: true,
            vip: false
          })
        });
        notify('账号已创建');
        modalRoot.innerHTML = '';
        renderAccounts();
        return;
      }
    }

    modalRoot.innerHTML = '';
    notify('已保存');
  } catch (e) {
    notify('保存失败: ' + e.message);
  }
}

// ========== 完整提示词弹窗 ==========
let fullPromptShot = null;
let fullPromptHighlightItems = [];

function updateFullPromptCount() {
  const editor = document.querySelector('#full-prompt-editor');
  const countEl = document.querySelector('#full-prompt-count');
  if (editor && countEl) {
    countEl.textContent = `${editor.value.length} 字`;
  }
}

async function openPromptModal(shotId) {
  const cell = document.querySelector(`.cell-edit[data-shot-id="${shotId}"][data-field="promptText"]`);
  const cellValue = cell ? cell.value : null;
  // 先把表格里尚未落盘的失焦编辑立即保存，避免与弹窗读取/保存产生竞态
  await flushPendingCellSave();
  try {
    const shot = await api(`/api/shots/${shotId}`);
    const promptText = cellValue !== null ? cellValue : (shot.promptText || '');
    fullPromptShot = shot;
    fullPromptHighlightItems = getShotHighlightItems(shot);
    const highlightedPrompt = buildPresetHighlightHtml(promptText, fullPromptHighlightItems);
    modalRoot.innerHTML = `
      <div class="modal-back full-prompt-back">
        <div class="modal full-prompt-modal">
          <div class="full-prompt-header">
            <h3>完整提示词 <small>第 ${shot.sequence} 镜</small></h3>
            <div class="full-prompt-tools">
              <span class="full-prompt-count" id="full-prompt-count"></span>
              <button class="btn-sm" type="button" data-action="copy-prompt-modal">复制</button>
              <button class="side-panel-close" type="button" data-action="close-prompt-modal" title="关闭并更新">✕</button>
            </div>
          </div>
          <div class="full-prompt-body">
            <div class="full-prompt-editor-wrap">
              <div class="prompt-highlight-backdrop full-prompt-highlight-backdrop" aria-hidden="true">${highlightedPrompt}</div>
              <textarea id="full-prompt-editor" class="full-prompt-editor" spellcheck="false" placeholder="请输入图片描述词…">${escapeHtml(promptText)}</textarea>
            </div>
          </div>
          <div class="full-prompt-footer">
            <span class="full-prompt-hint">可直接编辑；关闭弹窗后自动更新列表并保存</span>
            <div class="full-prompt-actions">
              <button class="btn-sm" type="button" data-action="copy-prompt-modal">复制</button>
              <button class="btn teal" type="button" data-action="close-prompt-modal">关闭并更新</button>
            </div>
          </div>
        </div>
      </div>`;
    const editor = document.querySelector('#full-prompt-editor');
    if (editor) {
      editor.addEventListener('input', updateFullPromptCount);
      updateFullPromptCount();
      editor.focus();
      const end = editor.value.length;
      editor.setSelectionRange(end, end);
    }
  } catch (e) {
    notify('加载分镜失败: ' + e.message);
  }
}

async function closePromptModal() {
  const modal = document.querySelector('.full-prompt-modal');
  if (!modal) return;
  const editor = modal.querySelector('#full-prompt-editor');
  const shot = fullPromptShot;
  const value = editor ? editor.value : '';
  const shotId = shot ? shot.id : null;
  const originalPrompt = shot ? (shot.promptText || '') : '';
  fullPromptShot = null;
  fullPromptHighlightItems = [];
  modalRoot.innerHTML = '';

  if (!shotId) return;
  // 关闭时立即把弹窗内的最新内容同步回分镜列表
  const cell = document.querySelector(`.cell-edit[data-shot-id="${shotId}"][data-field="promptText"]`);
  if (cell) {
    cell.value = value;
    refreshPromptHighlight(cell);
  }

  if (!shot) return;
  try {
    // 后端 PUT 为局部合并更新，只提交 promptText 即可
    const updated = await api(`/api/shots/${shotId}`, {
      method: 'PUT',
      body: JSON.stringify({ promptText: value })
    });
    if (updated) {
      applyPresetHighlightsToRow(shotId, updated.presetHighlights);
    }
    if (value !== originalPrompt) {
      notify('提示词已更新');
      if (cell) {
        cell.style.borderColor = 'var(--teal)';
        setTimeout(() => { if (cell.isConnected) cell.style.borderColor = ''; }, 800);
      }
    }
  } catch (e) {
    notify('提示词保存失败: ' + e.message);
  }
}

async function copyFullPrompt() {
  const editor = document.querySelector('#full-prompt-editor');
  if (!editor) return;
  const text = editor.value || '';
  try {
    if (navigator.clipboard && window.isSecureContext) {
      await navigator.clipboard.writeText(text);
    } else {
      editor.focus();
      editor.select();
      document.execCommand('copy');
      const end = editor.value.length;
      editor.setSelectionRange(end, end);
    }
    notify('提示词已复制');
  } catch (e) {
    notify('复制失败: ' + e.message);
  }
}

document.addEventListener('keydown', (e) => {
  if (e.key === 'Escape' && document.querySelector('.full-prompt-modal')) {
    closePromptModal();
  }
});

document.addEventListener('click', (e) => {
  if (e.target && e.target.classList && e.target.classList.contains('full-prompt-back')) {
    closePromptModal();
  }
});

// ========== 图片预览弹窗（主图/备选图） ==========
let imagePreviewState = null;

function buildShotGalleryUrls(shot) {
  const urls = [];
  const add = (url) => {
    const value = String(url || '').trim();
    if (value && !urls.includes(value)) urls.push(value);
  };
  add(shot?.mainImageUrl);
  (shot?.altImageUrls || []).forEach(add);
  return urls;
}

function closeImagePreview() {
  imagePreviewState = null;
  modalRoot.innerHTML = '';
}

function renderImagePreviewModal() {
  const state = imagePreviewState;
  if (!state || !state.urls.length) return;
  const currentUrl = state.urls[state.index];
  const isMain = !!currentUrl && currentUrl === state.mainUrl;
  const total = state.urls.length;
  const hasPrev = state.index > 0;
  const hasNext = state.index < total - 1;
  modalRoot.innerHTML = `
    <div class="image-preview-back">
      <div class="image-preview-modal" role="dialog" aria-modal="true" aria-label="图片预览">
        <div class="image-preview-header">
          <div class="image-preview-title">
            第 ${state.shot.sequence} 镜
            <span class="image-preview-role">${isMain ? '主图' : '备选图'}</span>
            <small>${state.index + 1} / ${total}</small>
          </div>
          <button class="image-preview-close" type="button" data-action="close-image-preview" title="关闭" aria-label="关闭">✕</button>
        </div>
        <div class="image-preview-stage">
          <button class="image-preview-nav prev" type="button" data-action="image-preview-prev" title="上一张" aria-label="上一张" ${hasPrev ? '' : 'disabled'}>‹</button>
          <img class="image-preview-img" src="${escapeHtml(currentUrl)}" alt="第 ${state.shot.sequence} 镜图片预览" />
          <button class="image-preview-nav next" type="button" data-action="image-preview-next" title="下一张" aria-label="下一张" ${hasNext ? '' : 'disabled'}>›</button>
        </div>
        <div class="image-preview-footer">
          <span class="image-preview-hint">← / → 切换图片 · Esc 关闭</span>
          <button class="btn image-preview-set-main ${isMain ? '' : 'teal'}" type="button"
            ${isMain ? 'disabled' : 'data-action="image-preview-set-main"'}
            data-main-url="${escapeHtml(currentUrl)}">${isMain ? '当前主图' : '设为主图'}</button>
        </div>
      </div>
    </div>`;
}

async function openShotImagePreview(shotId, imageUrl) {
  if (!shotId) return;
  try {
    const shot = await api(`/api/shots/${shotId}`);
    const urls = buildShotGalleryUrls(shot);
    const clickedUrl = String(imageUrl || '').trim();
    if (clickedUrl && !urls.includes(clickedUrl)) urls.push(clickedUrl);
    if (!urls.length) {
      notify('暂无可预览图片');
      return;
    }
    const index = clickedUrl ? Math.max(0, urls.indexOf(clickedUrl)) : 0;
    imagePreviewState = {
      shot,
      urls,
      index,
      mainUrl: String(shot.mainImageUrl || '').trim()
    };
    renderImagePreviewModal();
  } catch (e) {
    notify('加载图片失败: ' + e.message);
  }
}

function stepImagePreview(delta) {
  const state = imagePreviewState;
  if (!state) return;
  const nextIndex = Math.min(state.urls.length - 1, Math.max(0, state.index + delta));
  if (nextIndex === state.index) return;
  state.index = nextIndex;
  renderImagePreviewModal();
}

function syncImagePreviewMainState() {
  const state = imagePreviewState;
  const modal = modalRoot.querySelector('.image-preview-modal');
  if (!state || !modal) return;
  const currentUrl = state.urls[state.index];
  const isMain = !!currentUrl && currentUrl === state.mainUrl;
  const roleEl = modal.querySelector('.image-preview-role');
  if (roleEl) roleEl.textContent = isMain ? '主图' : '备选图';
  const btn = modal.querySelector('.image-preview-set-main');
  if (btn) {
    btn.disabled = isMain;
    btn.classList.toggle('teal', !isMain);
    btn.textContent = isMain ? '当前主图' : '设为主图';
    if (isMain) btn.removeAttribute('data-action');
    else btn.setAttribute('data-action', 'image-preview-set-main');
  }
}

async function setImagePreviewMain() {
  const state = imagePreviewState;
  if (!state) return;
  const url = state.urls[state.index];
  if (!url || url === state.mainUrl) return;
  const btn = modalRoot.querySelector('.image-preview-set-main');
  if (btn) btn.disabled = true;
  try {
    const updated = await api(`/api/shots/${state.shot.id}/select-main-image?imageUrl=${encodeURIComponent(url)}`, { method: 'POST' });
    if (!imagePreviewState || imagePreviewState !== state) return;
    if (updated) state.shot = updated;
    state.mainUrl = url;
    syncImagePreviewMainState();
    notify('设为主图成功');
    // 后台刷新分镜列表，不影响当前打开的预览框
    renderStory();
  } catch (e) {
    if (btn) btn.disabled = false;
    notify('设为主图失败: ' + e.message);
  }
}

document.addEventListener('keydown', (e) => {
  if (!imagePreviewState) return;
  if (e.key === 'Escape') {
    e.preventDefault();
    closeImagePreview();
  } else if (e.key === 'ArrowLeft') {
    e.preventDefault();
    stepImagePreview(-1);
  } else if (e.key === 'ArrowRight') {
    e.preventDefault();
    stepImagePreview(1);
  }
});

document.addEventListener('click', (e) => {
  if (e.target && e.target.classList && e.target.classList.contains('image-preview-back')) {
    closeImagePreview();
  }
});

// ========== 编辑分镜弹窗 ==========
async function openEditShot(shotId) {
  try {
    const shot = await api(`/api/shots/${shotId}`);
    modalRoot.innerHTML = `
      <div class="modal-back">
        <div class="modal shot-edit-modal">
          <div class="shot-edit-header">
            <h3>编辑分镜 <small style="color:#8899aa">第 ${shot.sequence} 镜</small></h3>
            <button class="side-panel-close" data-close>✕</button>
          </div>
          <div class="shot-edit-body">
            <div class="sp-block">
              <div class="sp-block-title">画面内容</div>
              <textarea id="shot-original-text" class="sp-plot" placeholder="分镜对应的小说原文…">${escapeHtml(shot.originalText || '')}</textarea>
            </div>
            <div class="sp-block">
              <div class="sp-block-title">场景描述</div>
              <textarea id="shot-scene-desc" class="sp-plot" placeholder="场景构图、镜头…">${escapeHtml(shot.sceneDescription || '')}</textarea>
            </div>
            <div class="sp-block">
              <div class="sp-block-title">图片描述词</div>
              <textarea id="shot-prompt" class="sp-plot" placeholder="AI 生图提示词…">${escapeHtml(shot.promptText || '')}</textarea>
            </div>
            <div class="sp-block">
              <div class="sp-block-title">标签（逗号分隔）</div>
              <input id="shot-tags" class="sp-tag-input" value="${(shot.tags || []).join(', ')}" placeholder="角色, 场景, 道具" />
            </div>
          </div>
          <div class="side-panel-footer">
            <button class="btn" data-close>取消</button>
            <button class="btn gold" data-action="save-shot-edit" data-shot-id="${shot.id}">保存</button>
          </div>
        </div>
      </div>`;
  } catch (e) {
    notify('加载分镜失败: ' + e.message);
  }
}

// ========== 删除分镜 ==========
async function deleteShot(shotId) {
  if (!await showConfirm({
    title: `删除分镜 #${shotId}？`,
    message: '删除后不可恢复。',
    confirmText: '删除'
  })) return;
  try {
    await api(`/api/shots/${shotId}`, { method: 'DELETE' });
    notify('分镜已删除');
    renderStory();
  } catch (e) {
    notify('删除失败: ' + e.message);
  }
}

// ========== 预设设置 - 左侧滑入面板 ==========
async function openPresetPanel() {
  if (!currentNovelId) { notify('请先选择小说'); return; }
  let preset = {};
  try { preset = await api(`/api/presets?novelId=${currentNovelId}`); } catch (e) {}

  const chars = (preset.characters || []).map(c => renderPresetItem(c, 'character')).join('');
  const scenes = (preset.scenes || []).map(c => renderPresetItem(c, 'scene')).join('');
  const props = (preset.props || []).map(c => renderPresetItem(c, 'prop')).join('');
  const allItems = chars + scenes + props;

  let panel = document.getElementById('preset-panel');
  if (!panel) {
    panel = document.createElement('div');
    panel.id = 'preset-panel';
    document.body.appendChild(panel);
  }
  panel.className = 'side-panel side-panel--left side-panel--open';
  panel.innerHTML = `
    <div class="side-panel-header">
      <h3>⚙ 预设设置</h3>
      <button class="side-panel-close" data-action="close-preset-panel">✕</button>
    </div>
    <div class="sp-toolbar">
      <span class="sp-selected">已选择 <b id="preset-selected-count">0</b> 个标签</span>
      <button class="btn-sm" data-action="preset-select-all">全部选择</button>
      <button class="btn-sm danger" data-action="preset-batch-delete">批量删除</button>
    </div>
    <div class="side-panel-body" id="preset-panel-body">
      <div class="sp-block">
        <div class="sp-plot-title-row">
          <div class="sp-block-title">剧情梗概</div>
          <button class="btn-sm teal" data-action="infer-plot-summary" id="btn-infer-plot-summary">推理剧情梗概</button>
        </div>
        <textarea id="preset-plot-summary" class="sp-plot" placeholder="**剧情梗概：** 概括本书主线与人物关系，供后续分镜推理参考…">${escapeHtml(preset.plotSummary || '')}</textarea>
        <details class="sp-prompt-cfg">
          <summary class="sp-prompt-cfg-label"><span>剧情推理提示词模板</span><span class="sp-prompt-hint">占位符：{小说完整内容}</span></summary>
          <textarea id="preset-plot-prompt-template" class="sp-plot sp-prompt-template" placeholder="请输入剧情推理提示词模板...">${escapeHtml(preset.plotPromptTemplate || '')}</textarea>
        </details>
        <details class="sp-prompt-cfg">
          <summary class="sp-prompt-cfg-label"><span>角色推理提示词模板</span><span class="sp-prompt-hint">占位符：{剧情梗概推理结果}、{小说内容}</span></summary>
          <textarea id="preset-character-prompt-template" class="sp-plot sp-prompt-template sp-prompt-template-lg" placeholder="请输入角色推理提示词模板...">${escapeHtml(preset.characterPromptTemplate || '')}</textarea>
        </details>
        <details class="sp-prompt-cfg">
          <summary class="sp-prompt-cfg-label"><span>场景推理提示词模板</span><span class="sp-prompt-hint">占位符：{剧情梗概}、{小说内容}</span></summary>
          <textarea id="preset-scene-prompt-template" class="sp-plot sp-prompt-template sp-prompt-template-lg" placeholder="请输入场景推理提示词模板...">${escapeHtml(preset.scenePromptTemplate || '')}</textarea>
        </details>
        <details class="sp-prompt-cfg">
          <summary class="sp-prompt-cfg-label"><span>道具推理提示词模板</span><span class="sp-prompt-hint">占位符：{剧情梗概}、{小说内容}</span></summary>
          <textarea id="preset-prop-prompt-template" class="sp-plot sp-prompt-template sp-prompt-template-lg" placeholder="请输入道具推理提示词模板...">${escapeHtml(preset.propPromptTemplate || '')}</textarea>
        </details>
      </div>
      <div class="sp-block">
        <div class="sp-block-head">
          <div class="sp-block-title">当前预设</div>
          <div class="sp-tabs">
            <button class="sp-tab active" data-tab="all" data-action="switch-preset-tab">全部</button>
            <button class="sp-tab" data-tab="character" data-action="switch-preset-tab">角色</button>
            <button class="sp-tab" data-tab="scene" data-action="switch-preset-tab">场景</button>
            <button class="sp-tab" data-tab="prop" data-action="switch-preset-tab">道具</button>
          </div>
        </div>
        <div class="sp-section active" data-section="all">
          <div class="preset-list" id="preset-all">${allItems || '<div class="sp-empty">暂无预设，切换到各分类添加或智能生成</div>'}</div>
        </div>
        <div class="sp-section" data-section="character">
          <div class="sp-section-title">角色</div>
          <div class="preset-list" id="preset-characters">${chars || '<div class="sp-empty">暂无角色</div>'}</div>
        </div>
        <div class="sp-section" data-section="scene">
          <div class="sp-section-title">场景</div>
          <div class="preset-list" id="preset-scenes">${scenes || '<div class="sp-empty">暂无场景</div>'}</div>
        </div>
        <div class="sp-section" data-section="prop">
          <div class="sp-section-title">道具</div>
          <div class="preset-list" id="preset-props">${props || '<div class="sp-empty">暂无道具</div>'}</div>
        </div>
      </div>
    </div>
    <div class="side-panel-footer sp-footer-btns">
      <button class="btn-sm teal" data-action="add-preset-item" data-type="character">＋ 角色</button>
      <button class="btn-sm teal" data-action="add-preset-item" data-type="scene">＋ 场景</button>
      <button class="btn-sm teal" data-action="add-preset-item" data-type="prop">＋ 道具</button>
      <button class="btn-sm" data-action="smart-character">智能角色</button>
      <button class="btn-sm" data-action="smart-scene">智能场景</button>
      <button class="btn-sm" data-action="smart-prop">智能道具</button>
      <button class="btn-sm gold" data-action="preset-batch-image">一键形象</button>
      <button class="btn-sm" data-action="preset-upload-cloud" title="仅上传当前主图到七牛云并替换为云盘链接">一键链接</button>
      <span class="sp-footer-spacer"></span>
      <button class="btn" data-action="close-preset-panel">取消</button>
      <button class="btn gold" data-action="save-preset">保存预设</button>
    </div>`;
  updatePresetSelectedCount();
}

function activatePresetTab(tabName) {
  document.querySelectorAll('.sp-tab').forEach(b => b.classList.toggle('active', b.dataset.tab === tabName));
  document.querySelectorAll('#preset-panel .sp-section').forEach(section => {
    section.classList.toggle('active', section.dataset.section === tabName);
  });
  const body = document.getElementById('preset-panel-body');
  if (body) body.scrollTo({ top: 0, behavior: 'smooth' });
}

function closePresetPanel() {
  const panel = document.getElementById('preset-panel');
  if (panel) {
    panel.className = 'side-panel side-panel--left';
    setTimeout(() => { panel.innerHTML = ''; }, 300);
  }
}

// ========== 预设编辑弹窗 ==========
// cardEl: 编辑时传入被编辑的卡片，新建时传入 null
// targetList: 新建时传入目标列表容器，用于插入新卡片
async function openPresetEditModal(type, name, desc, cardEl, targetList = null, options = {}) {
  const label = type === 'character' ? '角色' : type === 'scene' ? '场景' : '道具';
  const isNew = !cardEl && !options.asset;

  // 拆出描述中的类型专属字段，避免编辑时重复叠加
  const parsed = splitTypeSpecificDesc(type, desc);
  const baseDesc = parsed.base;

  // 根据类型生成不同的专属字段
  const typeFields = {
    character: `
      <div class="preset-edit-field">
        <label>外貌</label>
        <input id="preset-edit-appearance" type="text" placeholder="如：黑发长发、红瞳、高个子" />
      </div>
      <div class="preset-edit-field">
        <label>服饰</label>
        <input id="preset-edit-clothing" type="text" placeholder="如：古风长裙、现代休闲装" />
      </div>`,
    scene: `
      <div class="preset-edit-field">
        <label>时段</label>
        <select id="preset-edit-time">
          <option value="">不限</option>
          <option value="morning">清晨</option>
          <option value="noon">正午</option>
          <option value="afternoon">午后</option>
          <option value="evening">傍晚</option>
          <option value="night">夜晚</option>
        </select>
      </div>
      <div class="preset-edit-field">
        <label>氛围</label>
        <input id="preset-edit-mood" type="text" placeholder="如：温馨、压抑、热闹" />
      </div>`,
    prop: `
      <div class="preset-edit-field">
        <label>材质</label>
        <input id="preset-edit-material" type="text" placeholder="如：金属、木质、玉石" />
      </div>
      <div class="preset-edit-field">
        <label>年代风格</label>
        <select id="preset-edit-era">
          <option value="">不限</option>
          <option value="ancient">古代</option>
          <option value="medieval">中世纪</option>
          <option value="modern">现代</option>
          <option value="future">未来</option>
        </select>
      </div>`
  };

  // Load styles for dropdown
  let styles = [];
  try { styles = await api('/api/styles'); } catch (e) {}

  const styleOptions = styles.map(s =>
    `<option value="${s.id}">${escapeHtml(s.name)}</option>`
  ).join('');

  const assetCtx = options.asset || null;
  const existingImageUrls = assetCtx && Array.isArray(assetCtx.imageUrls)
    ? assetCtx.imageUrls.filter(Boolean)
    : parsePresetCardImageUrls(cardEl);
  const existingImageUrl = assetCtx?.imageUrl
    || cardEl?.dataset.imageUrl
    || cardEl?.querySelector('.preset-card-thumb')?.getAttribute('src')
    || existingImageUrls[existingImageUrls.length - 1]
    || '';

  modalRoot.innerHTML = `
    <div class="modal-back preset-edit-back">
      <div class="modal preset-edit-modal">
        <div class="preset-edit-header">
          <h3>${isNew ? '添加' : '编辑'}${label}<small>${isNew ? '' : escapeHtml(name)}</small></h3>
          <button class="side-panel-close" data-action="cancel-preset-edit">×</button>
        </div>
        <div class="preset-edit-body">
          <div class="preset-edit-left">
            <div class="preset-edit-field">
              <label>${label}名称</label>
              <input id="preset-edit-name" type="text" value="${escapeHtml(name)}" placeholder="请输入${label}名称" />
            </div>
            <div class="preset-edit-field">
              <label>描述 / 出处</label>
              <textarea id="preset-edit-desc" placeholder="描述该${label}的特征、背景或出处...">${escapeHtml(baseDesc)}</textarea>
            </div>
            ${typeFields[type] || ''}
            <div class="preset-edit-field">
              <label>画风库</label>
              <select id="preset-edit-style">
                <option value="">默认画风</option>
                ${styleOptions}
              </select>
            </div>
            <div class="preset-edit-field">
              <label>宽高比</label>
              <select id="preset-edit-ratio">
                <option value="9:16">9:16 竖版</option>
                <option value="4:3">4:3 横版</option>
                <option value="1:1">1:1 方形</option>
              </select>
            </div>
            <div class="preset-edit-field">
              <label>自定义提示词 <small style="color:#666">(可选，覆盖默认)</small></label>
              <textarea id="preset-edit-prompt" placeholder="输入自定义图片生成提示词..."></textarea>
            </div>
          </div>
          <div class="preset-edit-right">
            <div class="preset-edit-image-preview">
              ${existingImageUrl
                ? `<img class="preset-edit-image" src="${escapeHtml(existingImageUrl)}" alt="已生成图片" />`
                : `<div class="preset-edit-image-empty">
                点击「生成图片」预览效果
              </div>`}
              <button class="preset-edit-nav prev" data-action="preset-image-prev" title="上一张">‹</button>
              <button class="preset-edit-nav next" data-action="preset-image-next" title="下一张">›</button>
              <div class="preset-edit-image-counter"></div>
            </div>
            <div class="preset-edit-image-gallery" id="preset-edit-gallery"></div>
            <button class="preset-edit-generate-btn" data-action="generate-preset-image">生成图片</button>
          </div>
        </div>
        <div class="preset-edit-footer">
          <button class="btn" data-action="cancel-preset-edit">取消</button>
          <button class="btn gold" data-action="save-preset-edit">保存</button>
        </div>
      </div>
    </div>`;

  // Store reference to the card being edited and the original name
  const modal = modalRoot.querySelector('.preset-edit-modal');
  if (modal) {
    modal._editingCard = cardEl;
    modal._targetList = targetList;
    modal._assetContext = assetCtx;
    modal._presetType = type;
    modal._generatedImageUrl = existingImageUrl;
    modal._imageUrls = existingImageUrls;
    modal.dataset.originalName = name;
    renderPresetEditPreview(modal);

    // 回填类型专属字段（编辑模式）
    (TYPE_FIELD_LABELS[type] || []).forEach(def => {
      const val = parsed.values[def.label];
      if (!val) return;
      const el = modal.querySelector(`#${def.id}`);
      if (!el) return;
      if (def.isSelect) {
        // 反查 select 的 value（如 时段：清晨 → morning）
        const map = type === 'scene' ? TIME_LABELS : ERA_LABELS;
        const key = Object.keys(map).find(k => map[k] === val);
        el.value = key || '';
      } else {
        el.value = val;
      }
    });
  }

  // 新建模式下聚焦到名称输入框
  if (isNew) {
    setTimeout(() => {
      modal?.querySelector('#preset-edit-name')?.focus();
    }, 100);
  }
}

// 类型专属字段的标签定义（用于描述合并/拆分）
const TYPE_FIELD_LABELS = {
  character: [{ id: 'preset-edit-appearance', label: '外貌' }, { id: 'preset-edit-clothing', label: '服饰' }],
  scene: [{ id: 'preset-edit-time', label: '时段', isSelect: true }, { id: 'preset-edit-mood', label: '氛围' }],
  prop: [{ id: 'preset-edit-material', label: '材质' }, { id: 'preset-edit-era', label: '年代风格', isSelect: true }]
};

const TIME_LABELS = { morning: '清晨', noon: '正午', afternoon: '午后', evening: '傍晚', night: '夜晚' };
const ERA_LABELS = { ancient: '古代', medieval: '中世纪', modern: '现代', future: '未来' };

/** 将类型专属字段合并进描述文本，格式：基础描述 | 外貌：xxx | 服饰：xxx */
function mergeTypeSpecificDesc(type, baseDesc, modal) {
  const defs = TYPE_FIELD_LABELS[type] || [];
  const parts = [];
  if (baseDesc) parts.push(baseDesc);
  defs.forEach(def => {
    const el = modal.querySelector(`#${def.id}`);
    if (!el) return;
    let val = (el.value || '').trim();
    if (def.isSelect) {
      if (type === 'scene') val = TIME_LABELS[val] || '';
      else if (type === 'prop') val = ERA_LABELS[val] || '';
    }
    if (val) parts.push(`${def.label}：${val}`);
  });
  return parts.join(' | ');
}

/** 从描述文本中拆出类型专属字段，返回 { base, values: { label: value } } */
function splitTypeSpecificDesc(type, desc) {
  const defs = TYPE_FIELD_LABELS[type] || [];
  const result = { base: desc || '', values: {} };
  if (!desc) return result;
  const segs = desc.split('|').map(s => s.trim());
  const baseParts = [];
  segs.forEach(seg => {
    const m = seg.match(/^([^：]+)：(.*)$/);
    if (m) {
      const label = m[1].trim();
      const val = m[2].trim();
      const matched = defs.find(d => d.label === label);
      if (matched) {
        result.values[label] = val;
        return;
      }
    }
    if (seg) baseParts.push(seg);
  });
  result.base = baseParts.join(' | ');
  return result;
}

let _styleCache = null;
async function loadStyleList() {
  if (_styleCache) return _styleCache;
  try { _styleCache = await api('/api/styles'); } catch (e) { _styleCache = []; }
  return _styleCache;
}

/**
 * 根据预设类型构建图片生成提示词
 * 不同类型的专属字段会拼接成行为主体描述
 */
function buildPresetPrompt(type, name, desc, modal, customPrompt) {
  if (customPrompt) {
    return { typeName: type === 'character' ? '角色' : type === 'scene' ? '场景' : '道具', promptText: customPrompt };
  }

  let subject;
  let details = [];
  let negative = '';

  if (type === 'character') {
    const appearance = modal.querySelector('#preset-edit-appearance')?.value?.trim() || '';
    const clothing = modal.querySelector('#preset-edit-clothing')?.value?.trim() || '';
    subject = `角色形象：${name}`;
    if (desc) details.push(desc);
    if (appearance) details.push(`外貌：${appearance}`);
    if (clothing) details.push(`服饰：${clothing}`);
    negative = '多余手指，扭曲肢体，低分辨率，模糊';
  } else if (type === 'scene') {
    const time = modal.querySelector('#preset-edit-time')?.value || '';
    const mood = modal.querySelector('#preset-edit-mood')?.value?.trim() || '';
    const timeMap = { morning: '清晨', noon: '正午', afternoon: '午后', evening: '傍晚', night: '夜晚' };
    subject = `场景环境：${name}`;
    if (desc) details.push(desc);
    if (timeMap[time]) details.push(`时段：${timeMap[time]}`);
    if (mood) details.push(`氛围：${mood}`);
    negative = '人物，文字，水印，低分辨率，模糊';
  } else {
    const material = modal.querySelector('#preset-edit-material')?.value?.trim() || '';
    const era = modal.querySelector('#preset-edit-era')?.value || '';
    const eraMap = { ancient: '古代', medieval: '中世纪', modern: '现代', future: '未来' };
    subject = `道具特写：${name}`;
    if (desc) details.push(desc);
    if (material) details.push(`材质：${material}`);
    if (eraMap[era]) details.push(`年代风格：${eraMap[era]}`);
    negative = '人物，文字，水印，低分辨率，模糊';
  }

  const promptText = details.length > 0 ? `${subject}。${details.join('。')}` : subject;
  return {
    typeName: type === 'character' ? '角色' : type === 'scene' ? '场景' : '道具',
    promptText,
    negativePrompt: negative
  };
}

function renderPresetItem(item, type) {
  const label = type === 'character' ? '角色' : type === 'scene' ? '场景' : '道具';
  const imageUrls = Array.isArray(item.imageUrls) ? item.imageUrls.filter(Boolean) : [];
  const mainImageUrl = item.imageUrl || imageUrls[imageUrls.length - 1] || '';
  return `<div class="preset-card" data-type="${type}" data-image-url="${escapeHtml(mainImageUrl)}" data-image-urls="${escapeHtml(JSON.stringify(imageUrls))}">
    <input type="checkbox" class="preset-check" onchange="updatePresetSelectedCount()" />
    ${mainImageUrl ? `<img class="preset-card-thumb" src="${escapeHtml(mainImageUrl)}" alt="" data-action="edit-preset-item" data-type="${type}" title="共 ${imageUrls.length} 张图，点击查看/切换" style="cursor:pointer" />` : ''}
    <div class="preset-card-main">
      <div class="preset-card-title">${escapeHtml(item.name || '未命名')}</div>
      <div class="preset-card-desc">${escapeHtml(item.description || '暂无描述')}</div>
    </div>
    <div class="preset-card-actions">
      <button class="preset-act-add">添加</button>
      <button class="preset-act-edit" data-action="edit-preset-item" data-type="${type}" data-name="${escapeHtml(item.name || '')}" data-desc="${escapeHtml(item.description || '')}">编辑</button>
      <button class="preset-act-del" data-action="remove-preset-item" data-type="${type}" data-name="${escapeHtml(item.name || '')}">删除</button>
    </div>
  </div>`;
}

function presetItemKey(card) {
  const type = card.dataset.type || '';
  const name = card.querySelector('.preset-card-title')?.textContent?.trim() || '';
  const desc = card.querySelector('.preset-card-desc')?.textContent?.trim() || '';
  return `${type}\u0000${name}\u0000${desc}`;
}

function syncPresetCardCheck(source) {
  const card = source.closest('.preset-card');
  if (!card) return;
  const key = presetItemKey(card);
  document.querySelectorAll('#preset-panel-body .preset-card').forEach(other => {
    if (presetItemKey(other) !== key) return;
    const cb = other.querySelector('.preset-check');
    if (cb) cb.checked = source.checked;
  });
}

function collectSelectedPresetItems() {
  const map = new Map();
  document.querySelectorAll('#preset-panel-body .preset-check:checked').forEach(cb => {
    const card = cb.closest('.preset-card');
    if (!card) return;
    const type = card.dataset.type || '';
    const name = card.querySelector('.preset-card-title')?.textContent?.trim() || '';
    const description = card.querySelector('.preset-card-desc')?.textContent?.trim() || '';
    if (!type || !name) return;
    const key = `${type}\u0000${name}\u0000${description}`;
    if (!map.has(key)) {
      map.set(key, {
        type,
        name,
        description,
        imageUrl: card.dataset.imageUrl || ''
      });
    }
  });
  return Array.from(map.values());
}

function updatePresetSelectedCount() {
  const el = document.getElementById('preset-selected-count');
  if (!el) return;
  el.textContent = collectSelectedPresetItems().length;
}

// ========== 一键形象弹窗 ==========
function computeBatchAutoStylePrompt(modal, styleId) {
  const styles = modal?._styles || [];
  const style = styles.find(s => String(s.id) === String(styleId));
  if (!style) return '';
  const items = modal._items || [];
  const hasCharacter = items.some(it => it.type === 'character');
  const hasNonCharacter = items.some(it => it.type !== 'character');
  // 混合类型留空，由后端按条目类型分别解析对应画风提示词
  if (hasCharacter && hasNonCharacter) return '';
  return hasCharacter ? (style.description || '') : (style.sceneDescription || '');
}

async function openPresetBatchImageModal(externalItems = null, options = {}) {
  const isAssetContext = options.context === 'assets';
  let items;
  let contextNovelId;
  if (Array.isArray(externalItems)) {
    items = externalItems;
    contextNovelId = options.defaultNovelId || (items[0] && items[0].novelId) || currentNovelId;
  } else {
    if (!currentNovelId) { notify('请先选择小说'); return; }
    items = collectSelectedPresetItems();
    contextNovelId = currentNovelId;
  }
  if (!items.length) {
    notify('请先勾选要生成形象的角色/场景/道具');
    return;
  }

  let styles = [];
  let models = [];
  let setting = {};
  try { styles = await api('/api/styles'); } catch (e) {}
  try { models = await api('/api/gateway/models?capability=IMAGE_GEN'); } catch (e) {}
  if (contextNovelId) {
    try { setting = await api(`/api/comic-settings?novelId=${contextNovelId}`); } catch (e) {}
  }

  if (!models || models.length === 0) {
    notify('暂无可用生图模型，请先检查网关模型配置');
    return;
  }

  const defaultModelId = models.some(m => m.id === setting.imageModelId)
    ? setting.imageModelId
    : models[0].id;
  const defaultStyleId = styles.some(s => String(s.id) === String(setting.artStyleId))
    ? String(setting.artStyleId)
    : '';
  const defaultStyle = styles.find(s => String(s.id) === defaultStyleId);
  const defaultAutoStylePrompt = computeBatchAutoStylePrompt({ _styles: styles, _items: items }, defaultStyleId);
  const ratios = [
    { value: '9:16', label: '9:16 竖版' },
    { value: '4:3', label: '4:3 横版' },
    { value: '1:1', label: '1:1 方形' }
  ];
  const defaultRatio = ratios.some(r => r.value === setting.aspectRatio)
    ? setting.aspectRatio
    : '9:16';

  const typeLabel = t => t === 'character' ? '角色' : t === 'scene' ? '场景' : '道具';
  const styleOptions = [
    `<label class="pim-option"><input type="radio" name="pim-style" value="" ${defaultStyleId ? '' : 'checked'} /><span>不使用画风</span></label>`,
    ...styles.map(s => `<label class="pim-option"><input type="radio" name="pim-style" value="${s.id}" ${String(s.id) === defaultStyleId ? 'checked' : ''} /><span>${escapeHtml(s.name || '未命名')}</span></label>`)
  ].join('');
  const modelOptions = models.map(m =>
    `<label class="pim-option"><input type="radio" name="pim-model" value="${escapeHtml(m.id)}" ${m.id === defaultModelId ? 'checked' : ''} /><span>${escapeHtml(m.name ? `${m.name} · ${m.id}` : m.id)}</span></label>`
  ).join('');
  const ratioOptions = ratios.map(r =>
    `<label class="pim-option"><input type="radio" name="pim-ratio" value="${r.value}" ${r.value === defaultRatio ? 'checked' : ''} /><span>${r.label}</span></label>`
  ).join('');

  modalRoot.innerHTML = `
    <div class="modal-back preset-image-back">
      <div class="modal preset-image-modal">
        <div class="preset-edit-header">
          <h3>一键形象 <small>已勾选 ${items.length} 项</small></h3>
          <button class="side-panel-close" data-close>×</button>
        </div>
        <div class="pim-body">
          <div class="pim-selected">
            ${items.map(it => `<span class="pim-chip">${typeLabel(it.type)} · ${escapeHtml(it.name)}</span>`).join('')}
          </div>
          <div class="pim-section">
            <div class="pim-label">画风</div>
            <div class="pim-options">${styleOptions}</div>
          </div>
          <div class="pim-section">
            <div class="pim-label">生图模型</div>
            <div class="pim-options">${modelOptions}</div>
          </div>
          <div class="pim-section">
            <div class="pim-label">图片比例</div>
            <div class="pim-options">${ratioOptions}</div>
          </div>
          <div class="pim-section">
            <div class="pim-label">画风提示词 <small>角色使用角色画风，场景/道具使用场景道具画风；可手动编辑覆盖</small></div>
            <textarea id="preset-image-style-prompt" class="sp-plot" placeholder="选择画风后会自动填充对应类型提示词；混合类型留空则按条目类型自动匹配，也可直接手动输入覆盖...">${escapeHtml(defaultAutoStylePrompt)}</textarea>
          </div>
          <div class="pim-progress" id="preset-image-progress"></div>
        </div>
        <div class="preset-edit-footer">
          <button class="btn" data-close>关闭</button>
          <button class="btn gold" data-action="run-preset-batch-image">开始生成</button>
        </div>
      </div>
    </div>`;

  const modal = modalRoot.querySelector('.preset-image-modal');
  if (modal) {
    modal._items = items;
    modal._styles = styles;
    modal._running = false;
    modal._context = isAssetContext ? 'assets' : 'preset';
    modal._defaultNovelId = contextNovelId;
    modal._autoStylePrompt = defaultAutoStylePrompt;
  }
}

function parsePresetCardImageUrls(card) {
  const urls = [];
  const hasAttr = !!(card && card.dataset && card.dataset.imageUrls !== undefined);
  if (hasAttr) {
    try {
      const parsed = JSON.parse(card.dataset.imageUrls);
      if (Array.isArray(parsed)) {
        parsed.forEach(u => { if (u && !urls.includes(u)) urls.push(u); });
      }
    } catch (e) {}
  }
  if (!hasAttr) {
    const main = card?.dataset.imageUrl
      || card?.querySelector('.preset-card-thumb')?.getAttribute('src')
      || '';
    if (main) urls.push(main);
  }
  return urls;
}

function renderPresetEditPreview(modal) {
  if (!modal) return;
  const preview = modal.querySelector('.preset-edit-image-preview');
  if (!preview) return;
  const urls = modal._imageUrls || [];
  const main = modal._generatedImageUrl || '';
  preview.querySelectorAll('img, .preset-edit-image-empty').forEach(el => el.remove());
  if (main) {
    const img = document.createElement('img');
    img.className = 'preset-edit-image';
    img.src = main;
    img.alt = '已生成图片';
    preview.insertBefore(img, preview.firstChild);
  } else {
    const empty = document.createElement('div');
    empty.className = 'preset-edit-image-empty';
    empty.textContent = '点击「生成图片」预览效果';
    preview.insertBefore(empty, preview.firstChild);
  }
  let counter = preview.querySelector('.preset-edit-image-counter');
  if (!counter) {
    counter = document.createElement('div');
    counter.className = 'preset-edit-image-counter';
    preview.appendChild(counter);
  }
  const idx = urls.indexOf(main);
  counter.textContent = urls.length ? `${idx >= 0 ? idx + 1 : 1} / ${urls.length}` : '';
  counter.style.display = urls.length ? 'block' : 'none';
  const showNav = urls.length > 1;
  preview.querySelectorAll('.preset-edit-nav').forEach(btn => {
    btn.style.display = showNav ? 'flex' : 'none';
  });
  renderPresetEditGallery(modal);
}

async function switchPresetImageStep(modal, delta) {
  if (!modal) return;
  const urls = modal._imageUrls || [];
  if (urls.length <= 1) return;
  let idx = urls.indexOf(modal._generatedImageUrl);
  let nextIdx;
  if (idx < 0) {
    nextIdx = delta > 0 ? 0 : urls.length - 1;
  } else {
    nextIdx = (idx + delta + urls.length) % urls.length;
  }
  const imageUrl = urls[nextIdx];
  const type = modal._presetType || 'character';
  const matchName = modal.dataset.originalName
    || modal.querySelector('#preset-edit-name')?.value?.trim() || '';
  const navBtns = modal.querySelectorAll('.preset-edit-nav');
  navBtns.forEach(b => { b.disabled = true; });
  try {
    const res = await api('/api/presets/select-image', {
      method: 'POST',
      body: JSON.stringify({
        novelId: currentNovelId,
        type: type.toUpperCase(),
        name: matchName,
        imageUrl
      })
    });
    modal._generatedImageUrl = res.imageUrl || imageUrl;
    if (res.imageUrls && res.imageUrls.length) modal._imageUrls = res.imageUrls;
    renderPresetEditPreview(modal);
    updatePresetCardImageByName(type, matchName, modal._generatedImageUrl, modal._imageUrls);
  } catch (e) {
    notify('切换图片失败: ' + e.message);
  } finally {
    navBtns.forEach(b => { b.disabled = false; });
  }
}

function renderPresetEditGallery(modal) {
  const gallery = modal?.querySelector('#preset-edit-gallery');
  if (!gallery) return;
  const urls = modal._imageUrls || [];
  const main = modal._generatedImageUrl || '';
  if (!urls.length) {
    gallery.innerHTML = '';
    gallery.style.display = 'none';
    return;
  }
  gallery.style.display = 'flex';
  gallery.innerHTML = urls.map(url =>
    `<img class="preset-edit-gallery-item ${url === main ? 'selected' : ''}" src="${escapeHtml(url)}" alt="" data-action="select-preset-image" data-url="${escapeHtml(url)}" title="点击设为主图" />`
  ).join('');
}

function applyPresetCardImage(card, imageUrl, imageUrls) {
  const urls = Array.isArray(imageUrls) ? imageUrls.filter(Boolean) : parsePresetCardImageUrls(card);
  card.dataset.imageUrl = imageUrl || '';
  card.dataset.imageUrls = JSON.stringify(urls);
  if (!imageUrl) return;
  let img = card.querySelector('.preset-card-thumb');
  if (!img) {
    img = document.createElement('img');
    img.className = 'preset-card-thumb';
    img.alt = '';
    img.dataset.action = 'edit-preset-item';
    img.dataset.type = card.dataset.type || '';
    img.title = '点击查看/切换图片';
    img.style.cursor = 'pointer';
    const main = card.querySelector('.preset-card-main');
    if (main) card.insertBefore(img, main); else card.appendChild(img);
  }
  img.src = imageUrl;
  img.title = `共 ${urls.length} 张图`;
}

function updatePresetCardImageByName(type, name, imageUrl, imageUrls) {
  document.querySelectorAll(`.preset-card[data-type="${type}"]`).forEach(card => {
    const title = card.querySelector('.preset-card-title')?.textContent?.trim() || '';
    if (title !== name) return;
    applyPresetCardImage(card, imageUrl, imageUrls);
  });
}

function updatePresetCardImage(type, name, description, imageUrl, imageUrls) {
  document.querySelectorAll(`.preset-card[data-type="${type}"]`).forEach(card => {
    const title = card.querySelector('.preset-card-title')?.textContent?.trim() || '';
    const desc = card.querySelector('.preset-card-desc')?.textContent?.trim() || '';
    if (title !== name || desc !== description) return;
    applyPresetCardImage(card, imageUrl, imageUrls);
  });
}

async function runPresetBatchImageGeneration(target) {
  const modal = modalRoot.querySelector('.preset-image-modal');
  if (!modal || modal._running) return;
  const items = modal._items || [];
  if (!items.length) { notify('没有可生成的条目'); return; }

  const modelId = modal.querySelector('input[name="pim-model"]:checked')?.value || '';
  if (!modelId) { notify('请选择生图模型'); return; }
  const aspectRatio = modal.querySelector('input[name="pim-ratio"]:checked')?.value || '9:16';
  const styleId = modal.querySelector('input[name="pim-style"]:checked')?.value || '';
  const stylePromptValue = modal.querySelector('#preset-image-style-prompt')?.value?.trim() || '';
  const autoStylePrompt = String(modal._autoStylePrompt || '').trim();
  const isCustomStylePrompt = stylePromptValue !== autoStylePrompt;
  const styleRequest = isCustomStylePrompt
    ? { styleId: null, stylePrompt: stylePromptValue }
    : { styleId: styleId ? parseInt(styleId) : null, stylePrompt: '' };

  modal._running = true;
  const originalLabel = target.textContent;
  target.disabled = true;
  target.textContent = '生成中...';

  const progress = modal.querySelector('#preset-image-progress');
  progress.innerHTML = items.map((it, i) =>
    `<div class="pim-progress-row" data-index="${i}">
      <span class="pim-progress-name">${it.type === 'character' ? '角色' : it.type === 'scene' ? '场景' : '道具'} · ${escapeHtml(it.name)}</span>
      <span class="pim-progress-status">等待中</span>
    </div>`
  ).join('');

  let success = 0;
  let failed = 0;
  const isAssetContext = modal._context === 'assets';
  try {
    // 预设面板场景：先保存当前预设，确保刚编辑/推理出的条目不丢失
    if (!isAssetContext) {
      await api('/api/presets', {
        method: 'POST',
        body: JSON.stringify(collectPresetPayload())
      });
    }

    for (let i = 0; i < items.length; i++) {
      const item = items[i];
      const row = progress.querySelector(`.pim-progress-row[data-index="${i}"]`);
      const statusEl = row?.querySelector('.pim-progress-status');
      if (statusEl) {
        statusEl.textContent = '生成中...';
        statusEl.className = 'pim-progress-status running';
      }
      notify(`正在生成 ${i + 1}/${items.length}：${item.name}`);
      const itemNovelId = item.novelId || modal._defaultNovelId || currentNovelId;
      try {
        const res = await api('/api/presets/generate-image', {
          method: 'POST',
          body: JSON.stringify({
            novelId: itemNovelId,
            type: item.type,
            name: item.name,
            description: item.description,
            imageModelId: modelId,
            aspectRatio,
            styleId: styleRequest.styleId,
            stylePrompt: styleRequest.stylePrompt
          })
        });
        item.imageUrl = res.imageUrl;
        item.imageUrls = res.imageUrls || (item.imageUrls || []).concat(res.imageUrl);
        if (!isAssetContext) {
          updatePresetCardImage(item.type, item.name, item.description, res.imageUrl, item.imageUrls);
        }
        if (statusEl) {
          statusEl.textContent = '已完成';
          statusEl.className = 'pim-progress-status done';
        }
        success++;
      } catch (err) {
        if (statusEl) {
          statusEl.textContent = '失败: ' + err.message;
          statusEl.className = 'pim-progress-status fail';
        }
        failed++;
      }
    }

    if (success > 0) {
      if (isAssetContext) {
        await renderAssets();
      } else {
        await autoSavePresets();
      }
    }
    notify(`一键形象完成：成功 ${success} 项${failed ? `，失败 ${failed} 项` : ''}`);
  } catch (err) {
    notify('一键形象失败: ' + err.message);
  } finally {
    modal._running = false;
    if (document.body.contains(target)) {
      target.disabled = false;
      target.textContent = originalLabel;
    }
  }
}

async function uploadPresetImagesToCloud(button) {
  if (!currentNovelId) { notify('请先选择小说'); return; }
  const originalLabel = button?.textContent || '一键链接';
  if (button) {
    button.disabled = true;
    button.textContent = '上传中...';
  }
  try {
    const res = await api(`/api/presets/upload-to-cloud?novelId=${currentNovelId}`, { method: 'POST' });
    const groups = [
      ['character', res.characters || []],
      ['scene', res.scenes || []],
      ['prop', res.props || []]
    ];
    let count = 0;
    groups.forEach(([type, items]) => {
      items.forEach(item => {
        if (!item || !item.imageUrl) return;
        const urls = Array.isArray(item.imageUrls) ? item.imageUrls : [];
        updatePresetCardImage(type, item.name, item.description, item.imageUrl, urls);
        count++;
      });
    });
    notify(count > 0 ? `一键链接完成：${count} 项当前主图已转为云盘链接` : '没有可上传的当前主图');
    if (currentView === 'story' && currentNovelId) renderStory();
  } catch (e) {
    notify('一键链接失败: ' + e.message);
  } finally {
    if (button && document.body.contains(button)) {
      button.disabled = false;
      button.textContent = originalLabel;
    }
  }
}

// ========== 漫画设置弹窗 ==========
async function openComicSettings() {
  if (!currentNovelId) { notify('请先选择小说'); return; }
  await loadPromptCategories();
  let setting = {};
  try { setting = await api(`/api/comic-settings?novelId=${currentNovelId}`); } catch (e) {}

  let textModels = [];
  let imageModels = [];
  try { textModels = await api('/api/gateway/models?capability=CHAT'); } catch (e) {}
  try { imageModels = await api('/api/gateway/models?capability=IMAGE_GEN'); } catch (e) {}
  let styles = [];
  try { styles = await api('/api/styles'); } catch (e) {}
  let prompts = [];
  try { prompts = await api('/api/prompts'); } catch (e) {}

  modalRoot.innerHTML = `
    <div class="modal-back">
      <div class="modal comic-settings-modal">
        <h2>漫画设置</h2>
        <div class="form-grid">
          <div class="field full"><label>默认推理模板</label>
            <select id="comic-prompt-template">
              <option value="">-- 使用默认模板 --</option>
              ${prompts.filter(p => (p.category || '').trim() === 'INFERENCE_TEMPLATE').map(p => `<option value="${p.id}" ${String(setting.inferencePromptTemplateId ?? '') === String(p.id) ? 'selected' : ''}>${escapeHtml(p.title || '')}</option>`).join('')}
            </select>
          </div>
          <div class="field"><label>文本推理模型</label>
            <select id="comic-text-model">
              <option value="">-- 选择文本模型 --</option>
              ${textModels.map(m => `<option value="${escapeHtml(m.id)}" ${setting.textModelId === m.id ? 'selected' : ''} title="${escapeHtml(m.id)}">${escapeHtml(m.name || m.id)}${modelSupportsReference(m) ? '（支持垫图）' : ''}</option>`).join('')}
            </select>
          </div>
          <div class="field"><label>图片推理模型</label>
            <select id="comic-image-model">
              <option value="">-- 选择图片模型 --</option>
              ${imageModels.map(m => `<option value="${escapeHtml(m.id)}" ${setting.imageModelId === m.id ? 'selected' : ''} title="${escapeHtml(m.id)}">${escapeHtml(m.name || m.id)}${modelSupportsReference(m) ? '（支持垫图）' : '（不支持垫图）'}</option>`).join('')}
            </select>
          </div>
          <div class="field"><label>默认画风</label>
            <select id="comic-art-style">
              <option value="">-- 选择画风 --</option>
              ${styles.map(s => `<option value="${s.id}" ${setting.artStyleId == s.id ? 'selected' : ''}>${escapeHtml(s.name || '')}</option>`).join('')}
            </select>
          </div>
          <div class="field"><label>宽高比</label>
            <select id="comic-aspect-ratio">
              <option value="9:16" ${setting.aspectRatio === '9:16' ? 'selected' : ''}>9:16（竖屏）</option>
              <option value="4:3" ${setting.aspectRatio === '4:3' ? 'selected' : ''}>4:3（横屏）</option>
              <option value="1:1" ${setting.aspectRatio === '1:1' ? 'selected' : ''}>1:1（方形）</option>
            </select>
          </div>
          <div class="field full"><label>前缀提示词</label>
            <select id="comic-prefix">
              <option value="">-- 无前缀 --</option>
              ${prompts.filter(p => p.category === 'PREFIX_SUFFIX').map(p => `<option value="${p.id}" ${setting.prefixPrompt == p.id ? 'selected' : ''}>${escapeHtml(p.title || '')}</option>`).join('')}
            </select>
          </div>
          <div class="field full"><label>后缀提示词</label>
            <select id="comic-suffix">
              <option value="">-- 无后缀 --</option>
              ${prompts.filter(p => p.category === 'PREFIX_SUFFIX').map(p => `<option value="${p.id}" ${setting.suffixPrompt == p.id ? 'selected' : ''}>${escapeHtml(p.title || '')}</option>`).join('')}
            </select>
          </div>
        </div>
        <div class="modal-foot">
          <button class="btn" data-close>取消</button>
          <button class="btn gold" data-action="save-comic-settings">保存设置</button>
        </div>
      </div>
    </div>`;
}

// ========== 推理模板选择弹窗 ==========
async function loadInferTemplateOptions() {
  let templates = [];
  let setting = {};
  try {
    templates = await api(`/api/prompts?category=${encodeURIComponent('INFERENCE_TEMPLATE')}`);
  } catch (e) {
    templates = [];
  }
  if (!Array.isArray(templates)) templates = [];
  try {
    setting = await api(`/api/comic-settings?novelId=${currentNovelId}`);
  } catch (e) {
    setting = {};
  }
  const defaultId = setting && setting.inferencePromptTemplateId != null
    ? setting.inferencePromptTemplateId
    : null;
  return { templates, defaultId };
}

function renderInferTemplateOptions(templates, selectedId) {
  const selected = selectedId != null ? String(selectedId) : '';
  const exists = templates.some(t => String(t.id) === selected);
  let html = `<option value="" ${selected === '' ? 'selected' : ''}>-- 使用默认推理模板 --</option>`;
  if (selected !== '' && !exists) {
    html += `<option value="${escapeHtml(selected)}" selected>模板已失效（#${escapeHtml(selected)}），请重新选择</option>`;
  }
  html += templates.map(t => {
    const label = escapeHtml(t.title || `模板 #${t.id}`);
    return `<option value="${t.id}" ${String(t.id) === selected ? 'selected' : ''}>${label}</option>`;
  }).join('');
  return html;
}

async function openInferTemplateModal(shotId) {
  const data = await loadInferTemplateOptions();
  modalRoot.innerHTML = `
    <div class="modal-back">
      <div class="modal" style="width:min(480px,92vw)">
        <h2>推理图片描述词</h2>
        <div class="form-grid">
          <div class="field full"><label>推理提示词模板</label>
            <select id="infer-template-select">${renderInferTemplateOptions(data.templates, data.defaultId)}</select>
          </div>
        </div>
        <p style="color:#888;font-size:12px;margin:8px 0 0">默认模板来自漫画设置，可在此临时切换本次使用的模板。</p>
        <div class="modal-foot">
          <button class="btn" data-close>取消</button>
          <button class="btn teal" data-action="submit-single-infer" data-shot-id="${shotId}">开始推理</button>
        </div>
      </div>
    </div>`;
}

// ========== 插入分镜弹窗 ==========
function openInsertShotModal(position) {
  if (!currentNovelId) { notify('请先选择小说'); return; }
  if (!selectedStoryShotId) { notify('请先点击选中一行分镜'); return; }
  const anchorRow = document.querySelector(`.storyboard-table tbody tr[data-shot-id="${selectedStoryShotId}"]`);
  if (!anchorRow) { notify('请先点击选中一行分镜'); return; }
  const anchorSeq = (anchorRow.querySelector('.seq-num')?.textContent || '').trim();
  const anchorText = (anchorRow.querySelector('.cell-edit')?.value || '').trim();
  const positionLabel = position === 'BEFORE' ? '上方' : '下方';
  const previewText = anchorText
    ? (anchorText.length > 80 ? anchorText.slice(0, 80) + '…' : anchorText)
    : '（无画面内容）';
  modalRoot.innerHTML = `
    <div class="modal-back">
      <div class="modal insert-shot-modal">
        <h2>在第 ${escapeHtml(anchorSeq)} 个分镜${positionLabel}插入分镜</h2>
        <p class="insert-shot-anchor">当前选中分镜：${escapeHtml(previewText)}</p>
        <div class="field full">
          <label for="insert-shot-original-text">画面内容</label>
          <textarea id="insert-shot-original-text" placeholder="请输入新分镜的画面内容，可多行输入..."></textarea>
          <small class="insert-shot-hint">插入后生成 1 条待处理分镜，后续可继续推理词和生图。</small>
        </div>
        <div class="modal-foot">
          <button class="btn" data-close>取消</button>
          <button class="btn teal" data-action="confirm-insert-shot" data-anchor-id="${selectedStoryShotId}" data-position="${position}">插入分镜</button>
        </div>
      </div>
    </div>`;
  setTimeout(() => {
    const ta = document.querySelector('#insert-shot-original-text');
    if (ta) ta.focus();
  }, 0);
}

// ========== 批量操作范围选择弹窗 ==========
async function openBatchScopeModal(actionType) {
  if (!currentNovelId) { notify('请先选择小说'); return; }
  let templateField = '';
  if (actionType === 'infer') {
    const data = await loadInferTemplateOptions();
    templateField = `
      <div class="form-grid" style="margin-bottom:16px">
        <div class="field full"><label>推理提示词模板</label>
          <select id="batch-infer-template">${renderInferTemplateOptions(data.templates, data.defaultId)}</select>
        </div>
      </div>`;
  }
  modalRoot.innerHTML = `
    <div class="modal-back">
      <div class="modal" style="width:min(440px,92vw)">
        <h2>${actionType === 'infer' ? '批量推理提示词' : '批量生图'}</h2>
        ${templateField}
        <p style="color:#aaa;margin:10px 0 20px">选择操作范围：</p>
        <div style="display:flex;flex-direction:column;gap:12px">
          <button class="btn teal" style="width:100%;padding:14px" data-action="batch-scope" data-scope="page" data-type="${actionType}">
            <strong>当前页</strong><br/><small style="color:#aaa">仅处理当前页 ${storyPageSize > 0 ? storyPageSize : ''} 个分镜</small>
          </button>
          <button class="btn gold" style="width:100%;padding:14px" data-action="batch-scope" data-scope="all" data-type="${actionType}">
            <strong>全部镜头</strong><br/><small style="color:#aaa">处理全部 ${storyTotal} 个分镜</small>
          </button>
        </div>
        <div class="modal-foot">
          <button class="btn" data-close>取消</button>
        </div>
      </div>
    </div>`;
}

// ========== 初始化 ==========
function collectPresetItems(type) {
  const list = document.querySelector(`#preset-${type}s`);
  if (!list) return [];
  const items = [];
  list.querySelectorAll('.preset-card').forEach(el => {
    // 编辑态：input 元素
    const editNameInput = el.querySelector('.preset-edit-name');
    const editDescInput = el.querySelector('.preset-edit-desc');
    // 展示态：div 元素
    const titleDiv = el.querySelector('.preset-card-title');
    const descDiv = el.querySelector('.preset-card-desc');

    const name = editNameInput?.value || titleDiv?.textContent || '';
    const desc = editDescInput?.value || descDiv?.textContent || '';
    const imageUrl = el.dataset.imageUrl || el.querySelector('.preset-card-thumb')?.getAttribute('src') || '';
    const imageUrls = parsePresetCardImageUrls(el);
    if (name.trim()) items.push({ name: name.trim(), description: desc.trim(), type: type.toUpperCase(), imageUrl, imageUrls });
  });
  return items;
}

/**
 * 自动保存预设数据（删除/编辑等操作后自动调用）
 * 静默保存，失败时仅显示提示
 */
function collectPresetPayload() {
  return {
    novelId: currentNovelId,
    plotSummary: document.querySelector('#preset-plot-summary')?.value || '',
    plotPromptTemplate: document.querySelector('#preset-plot-prompt-template')?.value || '',
    characterPromptTemplate: document.querySelector('#preset-character-prompt-template')?.value || '',
    scenePromptTemplate: document.querySelector('#preset-scene-prompt-template')?.value || '',
    propPromptTemplate: document.querySelector('#preset-prop-prompt-template')?.value || '',
    characters: collectPresetItems('character'),
    scenes: collectPresetItems('scene'),
    props: collectPresetItems('prop')
  };
}

async function autoSavePresets() {
  if (!currentNovelId) return;
  try {
    await api('/api/presets', {
      method: 'POST',
      body: JSON.stringify(collectPresetPayload())
    });
    if (currentView === 'story' && document.querySelector('.storyboard-table')) renderStory();
  } catch (e) {
    notify('自动保存失败: ' + e.message);
  }
}

function refreshAllPresetList() {
  const allEl = document.querySelector('#preset-all');
  if (!allEl) return;
  const chars = document.querySelectorAll('#preset-characters .preset-card');
  const scenes = document.querySelectorAll('#preset-scenes .preset-card');
  const props = document.querySelectorAll('#preset-props .preset-card');
  let html = '';
  chars.forEach(el => html += el.outerHTML);
  scenes.forEach(el => html += el.outerHTML);
  props.forEach(el => html += el.outerHTML);
  allEl.innerHTML = html || '<div class="sp-empty">暂无预设</div>';
}

loadNovelList();
show('novels');
