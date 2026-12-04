const { createApp, ref, onMounted } = Vue;

let DeptTreeNode = {
    name: 'DeptTreeNode',
    props: {
        dept: { type: Object, required: true },
        level: { type: Number, default: 0 }
    },
    setup(props, { emit }) {
        const expanded = ref(true);
        const hasChildren = Vue.computed(() =>
            Array.isArray(props.dept.children) && props.dept.children.length > 0
        );

        return { expanded, hasChildren };
    },
    template: `
        <div class="da-dept-node-row" :style="{ paddingLeft: (level * 20) + 'px' }">
            <span class="da-dept-toggle"
                  :class="{ expanded: hasChildren && expanded, empty: !hasChildren }"
                  @click="hasChildren && (expanded = !expanded)">
                <i class="fas fa-chevron-right"></i>
            </span>
            <span class="da-dept-name">
                <i class="fas fa-building"></i>
                {{ dept.name }}
            </span>
            <span class="da-tag" :class="dept.status === 'ACTIVE' ? 'success' : 'muted'">
                {{ dept.status === 'ACTIVE' ? '正常' : '禁用' }}
            </span>
            <span class="da-dept-sort">排序 {{ dept.sort }}</span>
            <div class="da-dept-actions">
                <button class="da-action-btn" title="新增子部门"
                        @click="$emit('add-child', dept)">
                    <i class="fas fa-plus"></i>
                </button>
                <button class="da-action-btn" title="编辑"
                        @click="$emit('edit', dept)">
                    <i class="fas fa-pen"></i>
                </button>
                <button class="da-action-btn"
                        :class="dept.status === 'ACTIVE' ? 'warn' : 'success'"
                        :title="dept.status === 'ACTIVE' ? '禁用' : '启用'"
                        @click="$emit('toggle-status', dept)">
                    <i :class="dept.status === 'ACTIVE' ? 'fas fa-ban' : 'fas fa-circle-check'"></i>
                </button>
                <button class="da-action-btn danger" title="删除"
                        @click="$emit('delete', dept)">
                    <i class="fas fa-trash"></i>
                </button>
            </div>
        </div>
        <div v-if="hasChildren && expanded" class="da-dept-children">
            <dept-tree-node v-for="child in dept.children" :key="child.id"
                            :dept="child" :level="level + 1"
                            @edit="(d) => $emit('edit', d)"
                            @delete="(d) => $emit('delete', d)"
                            @toggle-status="(d) => $emit('toggle-status', d)"
                            @add-child="(d) => $emit('add-child', d)">
            </dept-tree-node>
        </div>
    `
};

createApp({
    components: { DeptTreeNode },
    setup() {
        const deptTree = ref([]);
        const allDeptsFlat = ref([]);
        const loading = ref(false);
        const isAdmin = ref(false);

        const formVisible = ref(false);
        const editingDept = ref(null);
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
            name: '',
            parentId: 0,
            sort: 0,
            status: 'ACTIVE'
        });
        const form = ref(defaultForm());

        const parentOptions = Vue.computed(() => {
            const opts = [{ value: 0, label: '— 顶级部门 —' }];
            const walk = (nodes, depth) => {
                for (const n of nodes) {
                    const prefix = '\u00A0\u00A0'.repeat(depth);
                    opts.push({ value: n.id, label: prefix + n.name });
                    if (n.children && n.children.length > 0) {
                        walk(n.children, depth + 1);
                    }
                }
            };
            walk(deptTree.value, 0);
            if (editingDept.value) {
                return opts.filter(o => o.value !== editingDept.value.id
                    && !isDescendant(editingDept.value.id, o.value));
            }
            return opts;
        });

        function isDescendant(ancestorId, candidateId) {
            if (ancestorId === candidateId) return true;
            const walk = (nodes) => {
                for (const n of nodes) {
                    if (n.id === ancestorId) {
                        const collect = (list) => {
                            for (const c of list) {
                                if (c.id === candidateId) return true;
                                if (collect(c.children || [])) return true;
                            }
                            return false;
                        };
                        return collect(n.children || []);
                    }
                    if (walk(n.children || [])) return true;
                }
                return false;
            };
            return walk(deptTree.value);
        }

        const flatten = (nodes, depth) => {
            let result = [];
            for (const n of nodes) {
                result.push({ ...n, _depth: depth });
                if (n.children && n.children.length > 0) {
                    result = result.concat(flatten(n.children, depth + 1));
                }
            }
            return result;
        };

        const loadDepts = async () => {
            loading.value = true;
            try {
                const body = await DA.apiGet('/sys/dept/tree-all');
                if (body && body.code === 200 && body.data) {
                    deptTree.value = body.data;
                    allDeptsFlat.value = flatten(body.data, 0);
                } else {
                    deptTree.value = [];
                    allDeptsFlat.value = [];
                }
            } catch (e) {
                console.error('[dept] 加载失败', e);
                DA.showToast(e.message || '加载失败');
                deptTree.value = [];
            } finally {
                loading.value = false;
            }
        };

        const openCreate = () => {
            editingDept.value = null;
            form.value = defaultForm();
            formVisible.value = true;
        };

        const openCreateChild = (parent) => {
            editingDept.value = null;
            form.value = { ...defaultForm(), parentId: parent.id };
            formVisible.value = true;
        };

        const openEdit = (dept) => {
            editingDept.value = dept;
            form.value = {
                name: dept.name,
                parentId: dept.parentId != null ? dept.parentId : 0,
                sort: dept.sort != null ? dept.sort : 0,
                status: dept.status || 'ACTIVE'
            };
            formVisible.value = true;
        };

        const closeForm = () => {
            formVisible.value = false;
            editingDept.value = null;
        };

        const onSubmitForm = async () => {
            if (!form.value.name.trim()) { DA.showToast('请输入部门名称'); return; }

            formSaving.value = true;
            try {
                const payload = {
                    name: form.value.name.trim(),
                    parentId: form.value.parentId != null ? Number(form.value.parentId) : 0,
                    sort: form.value.sort != null ? Number(form.value.sort) : 0,
                    status: form.value.status
                };
                if (editingDept.value) {
                    await DA.apiPut('/sys/dept/' + editingDept.value.id, payload);
                    DA.showToast('更新成功');
                } else {
                    await DA.apiPost('/sys/dept', payload);
                    DA.showToast('新增成功');
                }
                closeForm();
                await loadDepts();
            } catch (e) {
                console.error('[dept] 保存失败', e);
                DA.showToast(e.message || '保存失败');
            } finally {
                formSaving.value = false;
            }
        };

        const onToggleStatus = async (dept) => {
            const next = dept.status === 'ACTIVE' ? 'DISABLED' : 'ACTIVE';
            const verb = next === 'ACTIVE' ? '启用' : '禁用';
            const tone = next === 'ACTIVE' ? 'success' : 'warn';
            const ok = await showConfirm({
                title: `确认${verb}部门`,
                body: `部门「${dept.name}」`,
                hint: next === 'DISABLED' ? '禁用后，已分配该部门的用户数据权限将受影响' : '启用后恢复该部门',
                tone, okText: verb,
                icon: next === 'ACTIVE' ? 'fas fa-circle-check' : 'fas fa-ban'
            });
            if (!ok) return;
            try {
                await DA.apiPut('/sys/dept/' + dept.id + '/status?status=' + next, {});
                DA.showToast(verb + '成功');
                await loadDepts();
            } catch (e) {
                console.error('[dept] 切换状态失败', e);
                DA.showToast(e.message || '操作失败');
            }
        };

        const onDelete = async (dept) => {
            const ok = await showConfirm({
                title: '确认删除部门',
                body: `部门「${dept.name}」`,
                hint: '如果该部门下还有子部门或用户，删除将被拒绝',
                tone: 'danger', okText: '删除', icon: 'fas fa-trash-can'
            });
            if (!ok) return;
            try {
                await DA.apiDelete('/sys/dept/' + dept.id);
                DA.showToast('删除成功');
                await loadDepts();
            } catch (e) {
                console.error('[dept] 删除失败', e);
                DA.showToast(e.message || '删除失败');
            }
        };

        onMounted(async () => {
            const user = await DA.requireAuth();
            if (!user) return;
            const headerHost = document.getElementById('da-header-host');
            if (headerHost) {
                headerHost.innerHTML = DA.renderHeader({ active: 'dept', user: user });
                isAdmin.value = DA.isAdmin(user);
                DA.bindHeaderEvents();
            }
            loadDepts();
        });
        return {
            isAdmin, deptTree, allDeptsFlat, loading,
            formVisible, editingDept, formSaving, form,
            parentOptions,
            confirmVisible, confirmState,
            openCreate, openCreateChild, openEdit, closeForm, onSubmitForm,
            onFormMaskMouseDown, onFormMaskClick,
            onToggleStatus, onDelete,
            onConfirmOk, onConfirmCancel, onConfirmMaskMouseDown, onConfirmMaskClick
        };
    }
}).mount('#da-dept-app');