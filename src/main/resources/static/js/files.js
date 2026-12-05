const { createApp, ref, computed, onMounted } = Vue;

createApp({
    setup() {
        const data = ref([]);
        const loading = ref(false);

        const page = ref(1);
        const size = ref(20);
        const total = ref(0);
        const totalPages = computed(() => Math.max(1, Math.ceil(total.value / size.value)));

        let isAdmin = false;

        const loadData = async () => {
            loading.value = true;
            try {
                const params = new URLSearchParams({ page: page.value, size: size.value });
                const body = await DA.apiGet('/api/files?' + params.toString());
                if (body && body.code === 200 && body.data) {
                    data.value = body.data.records || [];
                    total.value = body.data.total || 0;
                }
            } catch (e) {
                console.error('[files] loadData 失败', e);
                DA.showToast(e.message || '加载失败');
            } finally {
                loading.value = false;
            }
        };

        const goPage = (p) => {
            page.value = p;
            loadData();
        };

        const formatTime = (t) => {
            if (!t) return '-';
            return String(t).replace('T', ' ').slice(0, 19);
        };

        const formatSize = (bytes) => {
            if (!bytes && bytes !== 0) return '-';
            const units = ['B', 'KB', 'MB', 'GB'];
            let i = 0;
            let val = Number(bytes);
            while (val >= 1024 && i < units.length - 1) { val /= 1024; i++; }
            return val.toFixed(1) + ' ' + units[i];
        };

        onMounted(async () => {
            const user = await DA.requireAdmin();
            if (!user) return;

            isAdmin = DA.isAdmin(user);
            const headerHost = document.getElementById('da-header-host');
            if (headerHost) {
                headerHost.innerHTML = DA.renderHeader({ active: 'files', user: user });
                DA.bindHeaderEvents();
            }
            loadData();
        });

        return {
            isAdmin, data, loading,
            page, size, total, totalPages,
            loadData, goPage,
            formatTime, formatSize
        };
    }
}).mount('#da-files-app');