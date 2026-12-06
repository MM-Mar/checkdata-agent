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
                if (resp.status === 401) { DA.logout(); }
                throw new Error('无权访问');
            }
            const json = await resp.json().catch(() => ({}));
            if (json.code && json.code !== 200) throw new Error(json.msg || '请求失败');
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

        onMounted(async () => {
            const user = await DA.requireAuth();
            if (!user) return;
            const headerHost = document.getElementById('da-header-host');
            if (headerHost) {
                headerHost.innerHTML = DA.renderHeader({ active: 'data', user: user });
                DA.bindHeaderEvents();
            }
            await loadTables();
        });

        return {
            loading, tables, columns, rows, selectedTable,
            keyword, page, size, total, tableFilter,
            filteredTables, totalPages, canExportSelected,
            selectTable, goPage, exportCsv, formatCell
        };
    }
}).mount('#da-data-app');