const { createApp, ref, computed, onMounted } = Vue;

createApp({
    setup() {
        const loading = ref(false);
        const tables = ref([]);
        const columns = ref([]);
        const rows = ref([]);
        const selectedTable = ref(null);
        const keyword = ref('');
        const page = ref(1);
        const size = ref(20);
        const total = ref(0);
        const tableFilter = ref('');
        const isAdminUser = ref(false);

        const showModal = ref(false);
        const modalMode = ref('insert');
        const formData = ref({});
        const modalSubmitting = ref(false);

        const filteredTables = computed(() => {
            const q = tableFilter.value.toLowerCase().trim();
            if (!q) return tables.value;
            return tables.value.filter(t =>
                t.name.toLowerCase().includes(q) ||
                t.label.toLowerCase().includes(q)
            );
        });

        const totalPages = computed(() => {
            if (!total.value) return 1;
            return Math.max(1, Math.ceil(total.value / size.value));
        });

        const headers = () => {
            const user = DA.getCurrentUser();
            const h = { 'Content-Type': 'application/json' };
            if (user && user.token) h['Authorization'] = 'Bearer ' + user.token;
            return h;
        };

        const apiGet = async (url) => {
            const resp = await fetch(url, { headers: headers() });
            if (resp.status === 401 || resp.status === 403) {
                if (resp.status === 401) DA.logout();
                throw new Error('无权访问');
            }
            const json = await resp.json().catch(() => ({}));
            if (json.code && json.code !== 200) throw new Error(json.msg || '请求失败');
            return json.data;
        };

        const apiWrite = async (method, url, body) => {
            const h = headers();
            delete h['Content-Type'];
            h['Content-Type'] = 'application/json';
            const resp = await fetch(url, { method, headers: h, body: body ? JSON.stringify(body) : undefined });
            if (resp.status === 401 || resp.status === 403) {
                if (resp.status === 401) DA.logout();
                throw new Error('无权访问');
            }
            const json = await resp.json().catch(() => ({}));
            if (json.code && json.code !== 200) throw new Error(json.msg || '操作失败');
            return json.data;
        };

        const loadTables = async () => {
            try {
                tables.value = await apiGet('/data/tables');
            } catch (e) {
                DA.showToast(e.message, 'error');
            }
        };

        const selectTable = async (t) => {
            selectedTable.value = t;
            page.value = 1;
            keyword.value = '';
            await loadRows();
        };

        const loadRows = async () => {
            if (!selectedTable.value) return;
            loading.value = true;
            try {
                const data = await apiGet(
                    `/data/${selectedTable.value.name}/rows?page=${page.value}&size=${size.value}`
                    + (keyword.value ? `&keyword=${encodeURIComponent(keyword.value)}` : '')
                );
                columns.value = data.columns || [];
                rows.value = data.rows || [];
                total.value = data.total || 0;
            } catch (e) {
                DA.showToast(e.message, 'error');
            } finally {
                loading.value = false;
            }
        };

        const goPage = async (p) => {
            page.value = p;
            await loadRows();
        };

        const canExportSelected = computed(() => {
            return !!(selectedTable.value && selectedTable.value.canExport);
        });

        const exportCsv = async () => {
            if (!selectedTable.value) return;
            if (!canExportSelected.value) {
                DA.showToast('当前角色无导出权限', 'error');
                return;
            }
            loading.value = true;
            try {
                const user = DA.getCurrentUser();
                const h = {};
                if (user && user.token) h['Authorization'] = 'Bearer ' + user.token;
                const resp = await fetch(`/data/${selectedTable.value.name}/export`, { headers: h });
                if (!resp.ok) throw new Error('导出失败');
                const blob = await resp.blob();
                const url = URL.createObjectURL(blob);
                const a = document.createElement('a');
                a.href = url;
                a.download = selectedTable.value.name + '.csv';
                a.click();
                URL.revokeObjectURL(url);
            } catch (e) {
                DA.showToast(e.message, 'error');
            } finally {
                loading.value = false;
            }
        };

        const formatCell = (v) => {
            if (v === null || v === undefined) return 'NULL';
            if (typeof v === 'string' && v.length > 80) return v.substring(0, 77) + '...';
            return v;
        };

        const findPkColumn = () => columns.value.find(c => c.primaryKey);

        const openInsertModal = () => {
            modalMode.value = 'insert';
            const fd = {};
            for (const c of columns.value) {
                if (c.primaryKey) continue;
                fd[c.name] = '';
            }
            formData.value = fd;
            showModal.value = true;
        };

        const openEditModal = (row) => {
            modalMode.value = 'edit';
            const fd = {};
            for (const c of columns.value) {
                fd[c.name] = row[c.name] === null ? '' : String(row[c.name]);
            }
            formData.value = fd;
            showModal.value = true;
        };

        const closeModal = () => {
            showModal.value = false;
            formData.value = {};
        };

        const normalizeFormData = () => {
            const out = {};
            for (const c of columns.value) {
                const raw = formData.value[c.name];
                if (raw === '' || raw === null || raw === undefined) {
                    if (!c.nullable) {
                        if (c.primaryKey && modalMode.value === 'insert') continue;
                        DA.showToast(`${c.name} 不能为空`, 'error');
                        return null;
                    }
                    out[c.name] = null;
                    continue;
                }
                let v = raw;
                const tn = (c.typeName || '').toUpperCase();
                if (tn.includes('INT') || tn.includes('BIGINT') || tn.includes('SMALLINT') || tn.includes('TINYINT')) {
                    const n = Number(raw);
                    if (Number.isNaN(n)) { DA.showToast(`${c.name} 需要数字`, 'error'); return null; }
                    v = n;
                } else if (tn.includes('DECIMAL') || tn.includes('FLOAT') || tn.includes('DOUBLE') || tn.includes('NUMERIC')) {
                    const n = Number(raw);
                    if (Number.isNaN(n)) { DA.showToast(`${c.name} 需要数字`, 'error'); return null; }
                    v = n;
                } else if (tn.includes('BOOL') || tn.includes('BIT')) {
                    v = raw === 'true' || raw === '1' || raw === 'yes';
                }
                out[c.name] = v;
            }
            return out;
        };

        const submitForm = async () => {
            const data = normalizeFormData();
            if (!data) return;
            modalSubmitting.value = true;
            try {
                if (modalMode.value === 'insert') {
                    await apiWrite('POST', `/data/${selectedTable.value.name}/rows`, data);
                    DA.showToast('新增成功', 'success');
                } else {
                    const pkCol = findPkColumn();
                    const pkVal = pkCol ? data[pkCol.name] : null;
                    const updatePayload = { ...data };
                    if (pkCol) delete updatePayload[pkCol.name];
                    await apiWrite('PUT', `/data/${selectedTable.value.name}/rows/${encodeURIComponent(pkVal)}`, updatePayload);
                    DA.showToast('更新成功', 'success');
                }
                closeModal();
                await loadRows();
            } catch (e) {
                DA.showToast(e.message, 'error');
            } finally {
                modalSubmitting.value = false;
            }
        };

        const confirmDelete = (row) => {
            const pkCol = findPkColumn();
            const pkVal = pkCol ? row[pkCol.name] : null;
            if (!confirm(`确定要删除 ${selectedTable.value.name} 中 ${pkCol.name}=${pkVal} 的行吗？此操作不可撤销。`)) return;
            loading.value = true;
            apiWrite('DELETE', `/data/${selectedTable.value.name}/rows/${encodeURIComponent(pkVal)}`)
                .then(() => {
                    DA.showToast('删除成功', 'success');
                    loadRows();
                })
                .catch(e => DA.showToast(e.message, 'error'))
                .finally(() => { loading.value = false; });
        };

        const triggerImportCsv = () => {
            const input = document.createElement('input');
            input.type = 'file';
            input.accept = '.csv';
            input.onchange = (e) => handleImportCsv(e.target.files[0]);
            input.click();
        };

        const handleImportCsv = async (file) => {
            if (!file) return;
            if (!confirm(`确定要导入 ${file.name} 到 ${selectedTable.value.name} 吗？CSV 首行需为列名，主键列将被跳过。`)) return;
            loading.value = true;
            try {
                const user = DA.getCurrentUser();
                const h = {};
                if (user && user.token) h['Authorization'] = 'Bearer ' + user.token;
                const fd = new FormData();
                fd.append('file', file);
                const resp = await fetch(`/data/${selectedTable.value.name}/import-csv`, {
                    method: 'POST', headers: h, body: fd
                });
                const json = await resp.json().catch(() => ({}));
                if (resp.ok && json.code === 200) {
                    DA.showToast(`导入成功，共 ${json.data.imported} 行`, 'success');
                    await loadRows();
                } else {
                    DA.showToast(json.msg || '导入失败', 'error');
                }
            } catch (e) {
                DA.showToast(e.message, 'error');
            } finally {
                loading.value = false;
            }
        };

        onMounted(async () => {
            const user = await DA.requireAuth();
            if (!user) return;
            isAdminUser.value = DA.isAdmin(user);
            const headerHost = document.getElementById('da-header-host');
            if (headerHost) {
                headerHost.innerHTML = DA.renderHeader({ active: 'data', user: user });
                DA.bindHeaderEvents();
            }
            await loadTables();
        });

        return {
            loading, tables, columns, rows, selectedTable,
            keyword, page, size, total, tableFilter, isAdminUser,
            filteredTables, totalPages, canExportSelected,
            showModal, modalMode, formData, modalSubmitting,
            selectTable, goPage, exportCsv, formatCell,
            openInsertModal, openEditModal, closeModal, submitForm, confirmDelete,
            triggerImportCsv, handleImportCsv
        };
    }
}).mount('#da-data-app');