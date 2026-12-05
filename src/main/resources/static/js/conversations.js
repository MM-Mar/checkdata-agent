const { createApp, ref, reactive, computed, onMounted } = Vue;

createApp({
    setup() {
        const data = ref([]);
        const loading = ref(false);
        const expandedRow = ref(null);

        const page = ref(1);
        const size = ref(20);
        const total = ref(0);
        const totalPages = computed(() => Math.max(1, Math.ceil(total.value / size.value)));

        const filter = reactive({
            conversationId: '',
            userId: '',
            status: '',
            startTime: '',
            endTime: ''
        });

        let isAdmin = false;

        const loadData = async () => {
            loading.value = true;
            try {
                const params = new URLSearchParams({ page: page.value, size: size.value });
                if (filter.conversationId) params.append('conversationId', filter.conversationId);
                if (filter.userId) params.append('userId', filter.userId);
                if (filter.status) params.append('status', filter.status);
                if (filter.startTime) params.append('startTime', filter.startTime.replace('T', ' ') + ':00');
                if (filter.endTime) params.append('endTime', filter.endTime.replace('T', ' ') + ':00');

                const body = await DA.apiGet('/conversations/page?' + params.toString());
                if (body && body.code === 200 && body.data) {
                    data.value = body.data.records || [];
                    total.value = body.data.total || 0;
                }
            } catch (e) {
                console.error('[conversations] loadData 失败', e);
                DA.showToast(e.message || '加载失败');
            } finally {
                loading.value = false;
            }
        };

        const toggleExpand = (row) => {
            expandedRow.value = expandedRow.value && expandedRow.value.id === row.id ? null : row;
        };

        const goPage = (p) => {
            page.value = p;
            expandedRow.value = null;
            loadData();
        };

        const resetFilter = () => {
            filter.conversationId = '';
            filter.userId = '';
            filter.status = '';
            filter.startTime = '';
            filter.endTime = '';
            page.value = 1;
            loadData();
        };

        const formatTime = (t) => {
            if (!t) return '-';
            return String(t).replace('T', ' ').slice(0, 19);
        };

        const truncate = (s, n) => {
            if (!s) return '-';
            return s.length > n ? s.slice(0, n) + '...' : s;
        };

        onMounted(async () => {
            const user = await DA.requireAdmin();
            if (!user) return;

            isAdmin = DA.isAdmin(user);
            const headerHost = document.getElementById('da-header-host');
            if (headerHost) {
                headerHost.innerHTML = DA.renderHeader({ active: 'conversations', user: user });
                DA.bindHeaderEvents();
            }
            loadData();
        });

        return {
            isAdmin, data, loading, expandedRow,
            page, size, total, totalPages, filter,
            loadData, toggleExpand, goPage, resetFilter,
            formatTime, truncate
        };
    }
}).mount('#da-conv-app');