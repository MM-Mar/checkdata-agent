const { createApp, ref, computed, onMounted, watch } = Vue;

createApp({
    setup() {
        const activeTab = ref('dashboard');
        const loading = ref(false);
        const overview = ref(null);
        const isAdmin = ref(false);
        const isEmployee = ref(false);

        const circumference = 2 * Math.PI * 48;
        const activeStats = computed(() => {
            if (!overview.value || !overview.value.activeStats) return null;
            return overview.value.activeStats;
        });
        const ringOffset = computed(() => {
            if (!activeStats.value) return circumference;
            return circumference * (1 - activeStats.value.ratio / 100);
        });

        // 分角色指标卡：employee 只看个人业绩（customer/film/inventory 被 SELF 拦截恒 0，不展示）
        const metricCards = computed(() => {
            if (isEmployee.value) {
                return [
                    { key: 'rentals', label: '我的租赁', icon: 'fas fa-shopping-cart', gradient: 'linear-gradient(135deg,#fa709a,#fee140)' },
                    { key: 'totalRevenue', label: '我的营收', icon: 'fas fa-dollar-sign', gradient: 'linear-gradient(135deg,#43e97b,#38f9d7)' },
                    { key: 'activeRentals', label: '在租中', icon: 'fas fa-clock', gradient: 'linear-gradient(135deg,#a8edea,#fed6e3)' },
                ];
            }
            return [
                { key: 'customers', label: '客户', icon: 'fas fa-users', gradient: 'linear-gradient(135deg,#667eea,#764ba2)' },
                { key: 'films', label: '影片', icon: 'fas fa-film', gradient: 'linear-gradient(135deg,#f093fb,#f5576c)' },
                { key: 'inventory', label: '库存', icon: 'fas fa-boxes-stacked', gradient: 'linear-gradient(135deg,#4facfe,#00f2fe)' },
                { key: 'totalRevenue', label: '总营收', icon: 'fas fa-dollar-sign', gradient: 'linear-gradient(135deg,#43e97b,#38f9d7)' },
                { key: 'rentals', label: '租赁次数', icon: 'fas fa-shopping-cart', gradient: 'linear-gradient(135deg,#fa709a,#fee140)' },
                { key: 'activeRentals', label: '在租中', icon: 'fas fa-clock', gradient: 'linear-gradient(135deg,#a8edea,#fed6e3)' },
            ];
        });

        const formatMoney = (v) => v == null ? '0.00' : Number(v).toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
        const formatNum = (v) => v == null ? '0' : Number(v).toLocaleString();
        const formatShortDate = (d) => d ? String(d).slice(5) : '';
        const barHeight = (v) => {
            if (!v || !trendMax.value) return 2;
            return Math.max(2, (Number(v) / trendMax.value) * 100);
        };
        const trendMax = computed(() => {
            if (!overview.value || !overview.value.trendMonthly) return 1;
            let max = 1;
            overview.value.trendMonthly.forEach(d => { const v = Number(d.rentals); if (v > max) max = v; });
            return max;
        });
        const revMax = computed(() => {
            if (!overview.value || !overview.value.trendMonthly) return 1;
            let max = 1;
            overview.value.trendMonthly.forEach(d => { const v = Number(d.revenue); if (v > max) max = v; });
            return max;
        });
        const barHeightRev = (v) => {
            if (!v || !revMax.value) return 2;
            return Math.max(2, (Number(v) / revMax.value) * 100);
        };
        const ratingMax = computed(() => {
            if (!overview.value || !overview.value.ratingDistribution) return 1;
            let max = 1;
            overview.value.ratingDistribution.forEach(r => { const v = Number(r.cnt); if (v > max) max = v; });
            return max;
        });
        const distWidth = (v) => v ? Math.max(5, (Number(v) / ratingMax.value) * 100) : 5;
        const ratingColor = (r) => ({ 'G':'#43e97b','PG':'#4facfe','PG-13':'#fa709a','R':'#f5576c','NC-17':'#764ba2' }[r] || '#667eea');

        const loadOverview = async () => {
            loading.value = true;
            try {
                const r = await DA.apiGet('/data/overview');
                if (r && r.code === 200 && r.data) {
                    const d = r.data;
                    overview.value = {
                        metrics: {
                            customers: Number(d.customers) || 0,
                            films: Number(d.films) || 0,
                            inventory: Number(d.inventory) || 0,
                            totalRevenue: Number(d.totalRevenue) || 0,
                            rentals: Number(d.rentals) || 0,
                            activeRentals: Number(d.activeRentals) || 0,
                        },
                        trendMonthly: (d.trendMonthly || d.trend30d || []).map(x => ({ day: x.month || x.day, rentals: x.rentals, revenue: x.revenue })),
                        periodStart: d.periodStart || '',
                        periodEnd: d.periodEnd || '',
                        snapshotDate: d.snapshotDate || '',
                        ratingDistribution: d.ratingDistribution || [],
                        topFilms: (d.topFilms || []).map(x => ({ title: x.title, rental_count: x.rentals || x.rental_count })),
                        topCustomers: (d.topCustomers || []).map(x => {
                            const name = x.name || '';
                            const parts = name.split(' ');
                            return {
                                first_name: parts[0] || '',
                                last_name: parts.slice(1).join(' ') || '',
                                total_spent: x.total_spent != null ? x.total_spent : (x.rentals || 0),
                                rental_count: x.rentals != null ? Number(x.rentals) : 0,
                            };
                        }),
                        activeStats: d.activeStats ? {
                            active: Number(d.activeStats.active) || 0,
                            inactive: Number(d.activeStats.inactive) || 0,
                            ratio: Number(d.activeStats.ratio) || 0,
                        } : { active: 0, inactive: 0, ratio: 0 },
                    };
                }
            } catch (e) { console.error('overview fail', e); }
            finally { loading.value = false; }
        };

        // ===== MANAGE =====
        const tables = ref([]);
        const selectedTable = ref('');
        const columns = ref([]);
        const rows = ref([]);
        const total = ref(0);
        const managePage = ref(1);
        const pageSize = 15;
        const manageKeyword = ref('');
        const loadingRows = ref(false);

        const currentTableInfo = computed(() => tables.value.find(t => t.name === selectedTable.value));
        const currentTableLabel = computed(() => currentTableInfo.value ? currentTableInfo.value.label : '');
        const editableColumns = computed(() => columns.value.filter(c => c.editable !== false));
        const totalPages = computed(() => Math.max(1, Math.ceil(total.value / pageSize)));

        const pageNumbers = computed(() => {
            const pages = [];
            const tp = totalPages.value, cp = managePage.value;
            if (tp <= 7) { for (let i = 1; i <= tp; i++) pages.push(i); return pages; }
            pages.push(1);
            if (cp > 3) pages.push('...');
            for (let i = Math.max(2, cp - 1); i <= Math.min(tp - 1, cp + 1); i++) pages.push(i);
            if (cp < tp - 2) pages.push('...');
            pages.push(tp);
            return pages;
        });

        const loadManage = async () => {
            if (!tables.value.length) await loadTables();
        };

        const loadTables = async () => {
            try {
                const r = await DA.apiGet('/data/tables');
                if (r && r.code === 200) {
                    tables.value = r.data;
                    if (!selectedTable.value && tables.value.length) {
                        selectedTable.value = tables.value[0].name;
                        await loadSchema();
                        await loadRows();
                    }
                }
            } catch (e) { console.error('tables fail', e); }
        };

        const selectTable = async (name) => {
            if (selectedTable.value === name) return;
            selectedTable.value = name;
            managePage.value = 1;
            manageKeyword.value = '';
            await loadSchema();
            await loadRows();
        };

        const loadSchema = async () => {
            try {
                const r = await DA.apiGet(`/data/${selectedTable.value}/schema`);
                if (r && r.code === 200) columns.value = r.data;
            } catch (e) { console.error('schema fail', e); }
        };

        const loadRows = async () => {
            if (!selectedTable.value) return;
            loadingRows.value = true;
            try {
                const params = new URLSearchParams({ page: managePage.value, size: pageSize });
                if (manageKeyword.value.trim()) params.set('keyword', manageKeyword.value.trim());
                const r = await DA.apiGet(`/data/${selectedTable.value}/rows?${params}`);
                if (r && r.code === 200) {
                    rows.value = r.data.rows || [];
                    total.value = r.data.total || 0;
                    if (r.data.columns) columns.value = r.data.columns;
                }
            } catch (e) { console.error('rows fail', e); }
            finally { loadingRows.value = false; }
        };

        const goPage = async (p) => { managePage.value = p; await loadRows(); };

        const maskVal = (v) => {
            if (!v || typeof v !== 'string') return v;
            const at = v.indexOf('@');
            if (at > 0) return v[0] + '***' + v.substring(at);
            return String(v)[0] + '***';
        };

        // ===== CRUD MODAL =====
        const showModal = ref(false);
        const editingPk = ref(null);
        const formData = ref({});
        const saving = ref(false);

        const formatDateForInput = (v) => {
            if (!v) return '';
            const s = String(v).replace('T', ' ').slice(0, 16);
            return s.replace(' ', 'T');
        };
        const openEdit = (row) => {
            editingPk.value = null;
            const d = {};
            columns.value.forEach(c => {
                if (row) {
                    if (c.primaryKey) editingPk.value = row[c.name];
                    let v = row[c.name];
                    if (v == null) d[c.name] = '';
                    else if (c.displayHint === 'datetime' || c.displayHint === 'date') d[c.name] = formatDateForInput(v);
                    else if (c.typeName === 'BOOLEAN' || c.typeName === 'TINYINT') d[c.name] = (v === true || v === 1) ? 'true' : 'false';
                    else d[c.name] = String(v);
                } else {
                    d[c.name] = '';
                }
            });
            formData.value = d;
            showModal.value = true;
        };

        const confirmDelete = (row) => {
            const pkCol = columns.value.find(c => c.primaryKey);
            if (!pkCol) return;
            const pkVal = row[pkCol.name];
            showConfirm(`确定删除这条 ${currentTableLabel.value} 数据吗？删除后不可恢复。`, async () => {
                try {
                    await DA.apiDelete(`/data/${selectedTable.value}/rows/${pkVal}`);
                    DA.toast('删除成功', 'success');
                    await loadRows();
                } catch (e) { DA.toast(e.message || '删除失败', 'error'); }
            });
        };

        // ===== 本地确认弹窗（common.js 无 DA.confirm，原删除按钮点击即抛错） =====
        const confirmVisible = ref(false);
        const confirmMsg = ref('');
        let confirmCb = null;
        const showConfirm = (msg, cb) => {
            confirmMsg.value = msg;
            confirmCb = cb;
            confirmVisible.value = true;
        };
        const confirmOk = async () => {
            const cb = confirmCb;
            confirmVisible.value = false;
            confirmCb = null;
            if (cb) await cb();
        };
        const confirmCancel = () => {
            confirmVisible.value = false;
            confirmCb = null;
        };

        const saveRow = async () => {
            const reqCol = editableColumns.value.find(c => !c.nullable && (!formData.value[c.name] || formData.value[c.name] === ''));
            if (reqCol) { DA.toast(`「${reqCol.label || reqCol.name}」为必填项`, 'error'); return; }
            saving.value = true;
            try {
                const pkCol = columns.value.find(c => c.primaryKey);
                const payload = {};
                Object.keys(formData.value).forEach(k => {
                    const col = columns.value.find(c => c.name === k);
                    if (!col || col.editable === false) return;
                    if (formData.value[k] === '' || formData.value[k] == null) return;
                    let v = formData.value[k];
                    if (col) {
                        if (col.displayHint === 'datetime' && v.includes('T')) v = v.replace('T', ' ') + ':00';
                        else if (col.displayHint === 'date' && v.includes('T')) v = v.split('T')[0];
                        if (col.typeName === 'BOOLEAN') v = v === 'true' || v === true;
                        else if (col.typeName && (col.typeName.includes('INT') || col.typeName === 'DECIMAL' || col.typeName === 'FLOAT')) v = Number(v);
                    }
                    payload[k] = v;
                });

                if (editingPk.value != null) {
                    const pkV = editingPk.value;
                    delete payload[pkCol.name];
                    await DA.apiPut(`/data/${selectedTable.value}/rows/${pkV}`, payload);
                    DA.toast('更新成功', 'success');
                } else {
                    await DA.apiPost(`/data/${selectedTable.value}/rows`, payload);
                    DA.toast('新增成功', 'success');
                }
                showModal.value = false;
                await loadRows();
            } catch (e) {
                DA.toast(e.message || '保存失败', 'error');
            } finally {
                saving.value = false;
            }
        };

        const exportCsv = async () => {
            try {
                const token = DA.getToken();
                const url = `/data/${selectedTable.value}/export`;
                const resp = await fetch(url, { headers: { satoken: token } });
                if (!resp.ok) throw new Error(`导出失败: ${resp.status}`);
                const blob = await resp.blob();
                const fname = resp.headers.get('Content-Disposition')?.match(/filename="?(.+?)"?$/)?.[1] || `${selectedTable.value}.csv`;
                const a = document.createElement('a');
                a.href = URL.createObjectURL(blob);
                a.download = decodeURIComponent(fname);
                a.click();
                URL.revokeObjectURL(a.href);
                DA.toast('导出成功', 'success');
            } catch (e) { DA.toast(e.message || '导出失败', 'error'); }
        };

        const exportExcel = async () => {
            try {
                const token = DA.getToken();
                const url = `/data/${selectedTable.value}/export-excel`;
                const resp = await fetch(url, { headers: { satoken: token } });
                if (!resp.ok) throw new Error(`导出失败: ${resp.status}`);
                const blob = await resp.blob();
                const fname = resp.headers.get('Content-Disposition')?.match(/filename\*=UTF-8''([^;]+)/)?.[1]
                    || resp.headers.get('Content-Disposition')?.match(/filename="?(.+?)"?$/)?.[1]
                    || `${selectedTable.value}_export.xlsx`;
                const a = document.createElement('a');
                a.href = URL.createObjectURL(blob);
                a.download = decodeURIComponent(fname.replace(/%20/g, ' '));
                a.click();
                URL.revokeObjectURL(a.href);
                DA.toast('Excel 导出成功', 'success');
            } catch (e) { DA.toast(e.message || '导出失败', 'error'); }
        };

        const importResult = ref(null);

        const importExcel = async () => {
            if (!isAdmin.value) { DA.toast('仅管理员可导入', 'error'); return; }
            const input = document.createElement('input');
            input.type = 'file';
            input.accept = '.xlsx,.xls';
            input.onchange = async () => {
                const file = input.files[0];
                if (!file) return;
                const form = new FormData();
                form.append('file', file);
                try {
                    const token = DA.getToken();
                    const resp = await fetch(`/data/${selectedTable.value}/import-excel`, {
                        method: 'POST',
                        headers: { satoken: token },
                        body: form
                    });
                    const data = await resp.json();
                    // R 包装：code===200 才算成功（此前误判 data.success 恒为 undefined，导入永远提示失败）
                    if (resp.ok && data && data.code === 200) {
                        const res = data.data || {};
                        importResult.value = {
                            table: currentTableLabel.value,
                            success: res.success || 0,
                            fail: res.fail || 0,
                            errors: res.errors || [],
                        };
                        if (res.fail > 0) DA.toast(`导入完成：成功 ${res.success} 条，失败 ${res.fail} 条`, 'error');
                        else DA.toast(`导入成功 ${res.success} 条`, 'success');
                        loadRows();
                    } else {
                        DA.toast((data && data.msg) || '导入失败', 'error');
                    }
                } catch (e) { DA.toast(e.message || '导入失败', 'error'); }
            };
            input.click();
        };

        // ===== 表分组（侧边栏） =====
        const TABLE_GROUPS = [
            { name: '交易数据', tables: ['payment', 'rental'] },
            { name: '主数据', tables: ['customer', 'film', 'actor', 'address', 'category', 'city', 'country', 'language', 'inventory', 'film_text'] },
            { name: '关联表', tables: ['film_actor', 'film_category'] },
        ];
        const groupedTables = computed(() => TABLE_GROUPS
            .map(g => ({ name: g.name, items: tables.value.filter(t => g.tables.includes(t.name)) }))
            .filter(g => g.items.length > 0));

        // ===== 编辑表单下拉（dept_id / user_id） =====
        const scopeRefs = ref({ depts: [], users: [] });
        const loadScopeRefs = async () => {
            try {
                const r = await DA.apiGet('/data/refs/scope');
                if (r && r.code === 200) {
                    scopeRefs.value = { depts: r.data.depts || [], users: r.data.users || [] };
                }
            } catch (e) { console.error('refs fail', e); }
        };

        // ===== INIT =====
        onMounted(async () => {
            const user = await DA.requireAuth();
            if (!user) return;
            const headerHost = document.getElementById('da-header-host');
            if (headerHost) {
                headerHost.innerHTML = DA.renderHeader({ active: 'data', user: user });
                DA.bindHeaderEvents();
            }
            isAdmin.value = DA.isAdmin(user);
            isEmployee.value = !isAdmin.value && Array.isArray(user.roles)
                && user.roles.some(r => r && r.code === 'employee');
            if (isAdmin.value) loadScopeRefs();
            await loadOverview();
            await loadTables();
        });

        return {
            activeTab, loading, overview, isAdmin, isEmployee,
            metricCards, formatMoney, formatNum, formatShortDate,
            barHeight, barHeightRev, revMax, trendMax, distWidth, ratingMax, ratingColor,
            circumference, activeStats, ringOffset,
            loadOverview, refreshAll: loadOverview,
            tables, groupedTables, selectedTable, columns, rows, total, managePage, pageSize,
            manageKeyword, loadingRows, currentTableInfo, currentTableLabel,
            editableColumns, totalPages, pageNumbers,
            loadManage, selectTable, loadSchema, loadRows, goPage, maskVal,
            showModal, editingPk, formData, saving, openEdit, confirmDelete, saveRow, exportCsv, exportExcel, importExcel, formatDateForInput,
            confirmVisible, confirmMsg, confirmOk, confirmCancel,
            scopeRefs, importResult
        };
    }
}).mount('#da-data-app');