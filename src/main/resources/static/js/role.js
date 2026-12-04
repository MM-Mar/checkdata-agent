const { createApp, ref, onMounted } = Vue;

createApp({
    setup() {
        const roles = ref([]);
        const loading = ref(false);
        const isAdmin = ref(false);

        const formVisible = ref(false);
        const editingRole = ref(null);
        const formSaving = ref(false);

        const confirmVisible = ref(false);
        const confirmState = ref({
            title: '', body: '', hint: '', tone: 'warn', okText: '确认',
            icon: 'fas fa-triangle-exclamation'
        });
        let confirmResolver = null;
        const confirmMaskDownOnMask = ref(false);
        const formMaskDownOnMask = ref(false);

        const showConfirm = (opts = {}) => {
            return new Promise((resolve) => {
                confirmState.value = {
                    title: opts.title || '确认操作',
                    body: opts.body || '',
                    hint: opts.hint || '',
                    tone: opts.tone || 'warn',
                    okText: opts.okText || '确认',
                    icon: opts.icon || 'fas fa-triangle-exclamation'
                };
                confirmResolver = resolve;
                confirmVisible.value = true;
            });
        };

        const onConfirmOk = () => {
            confirmVisible.value = false;
            if (confirmResolver) { confirmResolver(true); confirmResolver = null; }
        };
        const onConfirmCancel = () => {
            confirmVisible.value = false;
            if (confirmResolver) { confirmResolver(false); confirmResolver = null; }
        };
        const onConfirmMaskMouseDown = (e) => {
            confirmMaskDownOnMask.value = (e.target === e.currentTarget);
        };
        const onConfirmMaskClick = (e) => {
            if (e.target === e.currentTarget && confirmMaskDownOnMask.value) onConfirmCancel();
            confirmMaskDownOnMask.value = false;
        };

        const onFormMaskMouseDown = (e) => {
            formMaskDownOnMask.value = (e.target === e.currentTarget);
        };
        const onFormMaskClick = (e) => {
            if (e.target === e.currentTarget && formMaskDownOnMask.value) closeForm();
            formMaskDownOnMask.value = false;
        };

        const defaultForm = () => ({
            code: '',
            name: '',
            dataScope: 'DEPT',
            sort: 0,
            status: 'ACTIVE'
        });
        const form = ref(defaultForm());

        const loadRoles = async () => {
            loading.value = true;
            try {
                const body = await DA.apiGet('/sys/role/all');
                if (body && body.code === 200 && body.data) {
                    roles.value = body.data;
                } else {
                    roles.value = [];
                }
            } catch (e) {
                console.error('[role] 加载失败', e);
                DA.showToast(e.message || '加载失败');
                roles.value = [];
            } finally {
                loading.value = false;
            }
        };

        const openCreate = () => {
            editingRole.value = null;
            form.value = defaultForm();
            formVisible.value = true;
        };

        const openEdit = (role) => {
            editingRole.value = role;
            form.value = {
                code: role.code,
                name: role.name,
                dataScope: role.dataScope || 'DEPT',
                sort: role.sort != null ? role.sort : 0,
                status: role.status || 'ACTIVE'
            };
            formVisible.value = true;
        };

        const closeForm = () => {
            formVisible.value = false;
            editingRole.value = null;
        };

        const onSubmitForm = async () => {
            if (!form.value.code.trim()) { DA.showToast('请输入角色代码'); return; }
            if (!form.value.name.trim()) { DA.showToast('请输入角色名称'); return; }
            if (!form.value.dataScope) { DA.showToast('请选择数据范围'); return; }

            formSaving.value = true;
            try {
                const payload = {
                    code: form.value.code.trim(),
                    name: form.value.name.trim(),
                    dataScope: form.value.dataScope,
                    sort: form.value.sort != null ? Number(form.value.sort) : 0,
                    status: form.value.status
                };
                if (editingRole.value) {
                    await DA.apiPut('/sys/role/' + editingRole.value.id, payload);
                    DA.showToast('更新成功');
                } else {
                    await DA.apiPost('/sys/role', payload);
                    DA.showToast('新增成功');
                }
                closeForm();
                await loadRoles();
            } catch (e) {
                console.error('[role] 保存失败', e);
                DA.showToast(e.message || '保存失败');
            } finally {
                formSaving.value = false;
            }
        };

        const onToggleStatus = async (role) => {
            const next = role.status === 'ACTIVE' ? 'DISABLED' : 'ACTIVE';
            const verb = next === 'ACTIVE' ? '启用' : '禁用';
            const tone = next === 'ACTIVE' ? 'success' : 'warn';
            const ok = await showConfirm({
                title: `确认${verb}角色`,
                body: `角色「${role.name}」`,
                hint: next === 'DISABLED' ? '禁用后，已分配该角色的用户将失去对应权限' : '启用后恢复该角色的所有权限',
                tone, okText: verb,
                icon: next === 'ACTIVE' ? 'fas fa-circle-check' : 'fas fa-ban'
            });
            if (!ok) return;
            try {
                await DA.apiPut('/sys/role/' + role.id + '/status?status=' + next, {});
                DA.showToast(verb + '成功');
                await loadRoles();
            } catch (e) {
                console.error('[role] 切换状态失败', e);
                DA.showToast(e.message || '操作失败');
            }
        };

        const onDelete = async (role) => {
            const ok = await showConfirm({
                title: '确认删除角色',
                body: `角色「${role.name}」（${role.code}）`,
                hint: '如果该角色下还有用户，删除将被拒绝',
                tone: 'danger', okText: '删除', icon: 'fas fa-trash-can'
            });
            if (!ok) return;
            try {
                await DA.apiDelete('/sys/role/' + role.id);
                DA.showToast('删除成功');
                await loadRoles();
            } catch (e) {
                console.error('[role] 删除失败', e);
                DA.showToast(e.message || '删除失败');
            }
        };

        const formatTime = (iso) => {
            if (!iso) return '—';
            try {
                return new Date(iso).toLocaleString('zh-CN', {
                    year: 'numeric', month: '2-digit', day: '2-digit',
                    hour: '2-digit', minute: '2-digit'
                });
            } catch (e) { return iso; }
        };

        const DATA_SCOPE_LABELS = {
            ALL: '全部数据',
            DEPT_AND_SUB: '本部门及子部门',
            DEPT: '仅本部门',
            SELF: '仅本人'
        };
        const dataScopeLabel = (scope) => DATA_SCOPE_LABELS[scope] || '—';
        const dataScopeTagClass = (scope) => ({
            ALL: 'primary',
            DEPT_AND_SUB: 'info',
            DEPT: 'success',
            SELF: 'muted'
        }[scope] || '');

        onMounted(async () => {
            const user = await DA.requireAuth();
            if (!user) return;
            const headerHost = document.getElementById('da-header-host');
            if (headerHost) {
                headerHost.innerHTML = DA.renderHeader({ active: 'role', user: user });
                isAdmin.value = DA.isAdmin(user);
                DA.bindHeaderEvents();
            }
            loadRoles();
        });
        return {
            isAdmin, roles, loading,
            formVisible, editingRole, formSaving, form,
            confirmVisible, confirmState,
            openCreate, openEdit, closeForm, onSubmitForm,
            onFormMaskMouseDown, onFormMaskClick,
            onToggleStatus, onDelete,
            onConfirmOk, onConfirmCancel, onConfirmMaskMouseDown, onConfirmMaskClick,
            formatTime, dataScopeLabel, dataScopeTagClass
        };
    }
}).mount('#da-role-app');