const { createApp, ref, reactive, computed, onMounted, nextTick } = Vue;

createApp({
    setup() {
        const logs = ref([]);
        const loading = ref(false);
        const expandedId = ref(null);
        const expandedLog = ref(null);

        const page = ref(1);
        const size = ref(20);
        const total = ref(0);
        const totalPages = computed(() => Math.max(1, Math.ceil(total.value / size.value)));

        const filter = reactive({
            module: '',
            action: '',
            operatorUsername: '',
            success: '',
            startTime: '',
            endTime: ''
        });

        let isAdmin = false;

        const loadLogs = async () => {
            loading.value = true;
            try {
                const params = new URLSearchParams({ page: page.value, size: size.value });
                if (filter.module) params.append('module', filter.module);
                if (filter.action) params.append('action', filter.action);
                if (filter.operatorUsername) params.append('operatorUsername', filter.operatorUsername);
                if (filter.success) params.append('success', filter.success);
                if (filter.startTime) params.append('startTime', filter.startTime);
                if (filter.endTime) params.append('endTime', filter.endTime);

                const body = await DA.apiGet('/audit/page?' + params.toString());
                if (body && body.code === 200 && body.data) {
                    logs.value = body.data.records || [];
                    total.value = body.data.total || 0;
                }
            } catch (e) {
                console.error('[audit] loadLogs 失败', e);
                DA.showToast(e.message || '加载失败');
            } finally {
                loading.value = false;
            }
        };

        const toggleExpand = async (log) => {
            if (expandedId.value === log.id) {
                expandedId.value = null;
                expandedLog.value = null;
                return;
            }
            expandedId.value = log.id;
            try {
                const body = await DA.apiGet('/audit/' + log.id);
                if (body && body.code === 200 && body.data) {
                    expandedLog.value = body.data;
                } else {
                    expandedLog.value = log;
                }
            } catch (e) {
                expandedLog.value = log;
            }
        };

        const goPage = (p) => {
            page.value = p;
            expandedId.value = null;
            expandedLog.value = null;
            loadLogs();
        };

        const resetFilter = () => {
            filter.module = '';
            filter.action = '';
            filter.operatorUsername = '';
            filter.success = '';
            filter.startTime = '';
            filter.endTime = '';
            page.value = 1;
            loadLogs();
        };

        const exportData = async () => {
            try {
                const params = new URLSearchParams();
                if (filter.module) params.append('module', filter.module);
                if (filter.action) params.append('action', filter.action);
                if (filter.operatorUsername) params.append('operatorUsername', filter.operatorUsername);
                if (filter.success) params.append('success', filter.success);
                if (filter.startTime) params.append('startTime', filter.startTime);
                if (filter.endTime) params.append('endTime', filter.endTime);

                const body = await DA.apiGet('/audit/export?' + params.toString());
                if (body && body.code === 200 && Array.isArray(body.data)) {
                    downloadCsv(body.data);
                } else {
                    DA.showToast('导出失败');
                }
            } catch (e) {
                DA.showToast(e.message || '导出失败');
            }
        };

        const downloadCsv = (rows) => {
            const headers = ['ID', '模块', '操作', '目标ID', '操作人ID', '操作人', 'IP', '结果', '耗时ms', '错误信息', '创建时间'];
            const lines = [headers.join(',')];
            rows.forEach(r => {
                const line = [
                    r.id, r.module, r.action, r.targetId || '', r.operatorId,
                    r.operatorUsername, r.clientIp || '', r.success ? '成功' : '失败',
                    r.durationMs || '', (r.errorMsg || '').replace(/"/g, '""'),
                    r.createdAt || ''
                ].map(v => `"${v}"`).join(',');
                lines.push(line);
            });
            const csv = '\uFEFF' + lines.join('\n');
            const blob = new Blob([csv], { type: 'text/csv;charset=utf-8' });
            const url = URL.createObjectURL(blob);
            const a = document.createElement('a');
            a.href = url;
            a.download = `audit-log-${new Date().toISOString().slice(0,10)}.csv`;
            document.body.appendChild(a);
            a.click();
            document.body.removeChild(a);
            URL.revokeObjectURL(url);
        };

        const formatTime = (t) => {
            if (!t) return '-';
            return String(t).replace('T', ' ').slice(0, 19);
        };
        const formatMs = (ms) => {
            if (!ms && ms !== 0) return '-';
            return ms + 'ms';
        };
        const prettyJson = (str) => {
            if (!str) return '';
            try { return JSON.stringify(JSON.parse(str), null, 2); } catch { return str; }
        };

        onMounted(async () => {
            const user = await DA.requireAdmin();
            if (!user) return;

            isAdmin = DA.isAdmin(user);
            const headerHost = document.getElementById('da-header-host');
            if (headerHost) {
                headerHost.innerHTML = DA.renderHeader({ active: 'audit', user: user });
                DA.bindHeaderEvents();
            }
            loadLogs();
        });

        return {
            isAdmin, logs, loading, expandedId, expandedLog,
            page, size, total, totalPages, filter,
            loadLogs, toggleExpand, goPage, resetFilter, exportData,
            formatTime, formatMs, prettyJson
        };
    }
}).mount('#da-audit-app');