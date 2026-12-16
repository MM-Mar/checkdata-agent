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
                        topCustomers: (d.topCustomers || []).map(x => ({
                            name: x.name || '',
                            total_spent: x.total_spent != null ? x.total_spent : (x.rentals || 0),
                            rental_count: x.rentals != null ? Number(x.rentals) : 0,
                        })),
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

        // ===== EMPLOYEE WORKBENCH（员工工作台 · 5 导航页） =====
        const wb = ref(null);            // { username, nickname, deptName, quick, todayBrief, monthPerf, recentRentals, recentPayments }
        const wbTasks = ref({ overdue: [], active: [], overdueTotal: 0, activeTotal: 0 });
        const wbTab = ref('tasks');      // tasks 待办催还 | active 在租清单 | orders 我的订单 | customers 我的客户 | films 影片目录
        const wbOrders = ref({ orders: [], total: 0, page: 1 });
        const wbCustomers = ref({ customers: [], total: 0, page: 1 });
        const wbFilms = ref({ films: [], total: 0, page: 1, keyword: '' });
        const wbLoading = ref(false);

        const wbTabBadge = (key) => {
            if (key === 'tasks') return wbTasks.value.overdueTotal;
            if (key === 'active') return wbTasks.value.activeTotal;
            return 0;
        };
        const switchWbTab = async (key) => {
            wbTab.value = key;
            if (key === 'orders' && !wbOrders.value.orders.length) await loadWorkbenchOrders(1);
            if (key === 'customers' && !wbCustomers.value.customers.length) await loadWorkbenchCustomers(1);
            if (key === 'films' && !wbFilms.value.films.length) await loadWorkbenchFilms(1);
        };

        const loadWorkbench = async () => {
            wbLoading.value = true;
            try {
                const r = await DA.apiGet('/data/biz/employee/workbench');
                if (r && r.code === 200) wb.value = r.data;
            } catch (e) { console.error('workbench fail', e); }
            finally { wbLoading.value = false; }
        };
        const loadWorkbenchTasks = async () => {
            try {
                const r = await DA.apiGet('/data/biz/employee/tasks');
                if (r && r.code === 200) {
                    wbTasks.value = {
                        overdue: r.data.overdue || [],
                        active: r.data.active || [],
                        overdueTotal: Number(r.data.overdueTotal) || 0,
                        activeTotal: Number(r.data.activeTotal) || 0,
                    };
                }
            } catch (e) { console.error('tasks fail', e); }
        };
        const loadWorkbenchOrders = async (page = 1) => {
            try {
                const r = await DA.apiGet('/data/biz/employee/orders', { page, size: 15 });
                if (r && r.code === 200) {
                    wbOrders.value = { orders: r.data.orders || [], total: Number(r.data.total) || 0, page };
                }
            } catch (e) { console.error('orders fail', e); }
        };
        const loadWorkbenchCustomers = async (page = 1) => {
            try {
                const r = await DA.apiGet('/data/biz/employee/customers', { page, size: 15 });
                if (r && r.code === 200) {
                    wbCustomers.value = { customers: r.data.customers || [], total: Number(r.data.total) || 0, page };
                }
            } catch (e) { console.error('customers fail', e); }
        };
        const loadWorkbenchFilms = async (page = 1) => {
            try {
                const params = { page, size: 15 };
                if (wbFilms.value.keyword) params.keyword = wbFilms.value.keyword;
                const r = await DA.apiGet('/data/biz/employee/films/catalog', params);
                if (r && r.code === 200) {
                    wbFilms.value = { films: r.data.films || [], total: Number(r.data.total) || 0, page, keyword: wbFilms.value.keyword };
                }
            } catch (e) { console.error('films fail', e); }
        };
        const refreshWorkbench = async () => {
            await Promise.all([loadWorkbench(), loadWorkbenchTasks(), loadWorkbenchOrders(wbOrders.value.page || 1)]);
        };
        const searchCatalog = async () => {
            wbFilms.value.page = 1;
            await loadWorkbenchFilms(1);
        };

        // 订单详情弹窗（含该客户历史租赁 + 作废入口）
        const orderDetailVisible = ref(false);
        const orderDetail = ref(null);
        const openOrderDetail = async (rentalId) => {
            try {
                const r = await DA.apiGet(`/data/biz/employee/orders/${rentalId}/detail`);
                if (r && r.code === 200) {
                    orderDetail.value = r.data;
                    orderDetailVisible.value = true;
                } else {
                    DA.toast((r && r.msg) || '加载订单详情失败', 'error');
                }
            } catch (e) { console.error('order detail fail', e); }
        };
        const cancelMyOrder = (rentalId) => {
            showConfirm('作废后该订单将保留灰显留痕，且不可再归还。确认作废这张订单吗？', async () => {
                try {
                    const r = await DA.apiPut(`/data/biz/employee/orders/${rentalId}/cancel`, {});
                    if (r && r.code === 200) {
                        DA.toast('订单已作废（当天错单闭环）', 'success');
                        orderDetailVisible.value = false;
                        await refreshWorkbench();
                    } else {
                        DA.toast((r && r.msg) || '作废失败', 'error');
                    }
                } catch (e) { DA.toast(e.message || '作废失败', 'error'); }
            });
        };

        // 客户详情弹窗
        const customerDetailVisible = ref(false);
        const customerDetail = ref(null);
        const openCustomerDetail = async (customerId) => {
            try {
                const r = await DA.apiGet(`/data/biz/employee/customers/${customerId}/detail`);
                if (r && r.code === 200) {
                    customerDetail.value = r.data;
                    customerDetailVisible.value = true;
                } else {
                    DA.toast((r && r.msg) || '加载客户详情失败', 'error');
                }
            } catch (e) { console.error('customer detail fail', e); }
        };

        // 影片卡片弹窗
        const filmCardVisible = ref(false);
        const filmCard = ref(null);
        const openFilmCard = async (filmId) => {
            try {
                const r = await DA.apiGet(`/data/biz/employee/films/${filmId}/card`);
                if (r && r.code === 200) {
                    filmCard.value = r.data;
                    filmCardVisible.value = true;
                } else {
                    DA.toast((r && r.msg) || '加载影片卡片失败', 'error');
                }
            } catch (e) { console.error('film card fail', e); }
        };

        // 开单弹窗（客户核对卡：电话+城市+标签+累计单量；搜不到可登记新客户）
        const orderVisible = ref(false);
        const orderCustomerKw = ref('');
        const orderCustomerList = ref([]);
        const orderSelCustomer = ref(null);
        const orderFilmKw = ref('');
        const orderFilmList = ref([]);
        const orderSelFilm = ref(null);
        const ordering = ref(false);
        // 登记新客户
        const regVisible = ref(false);
        const regName = ref('');
        const regPhone = ref('');
        const regCity = ref('上海市');
        const regSaving = ref(false);
        const REG_CITIES = ['上海市', '杭州市', '南京市', '广州市'];

        const searchOrderCustomers = async () => {
            const kw = orderCustomerKw.value.trim();
            if (!kw) { orderCustomerList.value = []; return; }
            try {
                const r = await DA.apiGet('/data/biz/employee/customers/search', { keyword: kw });
                if (r && r.code === 200) orderCustomerList.value = r.data || [];
            } catch (e) { console.error('customer search fail', e); }
        };
        const searchOrderFilms = async () => {
            const kw = orderFilmKw.value.trim();
            if (!kw) { orderFilmList.value = []; return; }
            try {
                const r = await DA.apiGet('/data/biz/employee/films', { keyword: kw });
                if (r && r.code === 200) orderFilmList.value = r.data || [];
            } catch (e) { console.error('film search fail', e); }
        };
        const openOrder = (filmId) => {
            orderVisible.value = true;
            orderCustomerKw.value = '';
            orderCustomerList.value = [];
            orderSelCustomer.value = null;
            orderFilmKw.value = '';
            orderFilmList.value = [];
            orderSelFilm.value = null;
            // 影片目录 [租给客户] 预选开单
            if (filmId && wbFilms.value.films.length) {
                const f = wbFilms.value.films.find(x => String(x.film_id) === String(filmId));
                if (f) orderSelFilm.value = f;
            }
        };
        const submitOrder = async () => {
            if (!orderSelCustomer.value || !orderSelFilm.value) {
                DA.toast('请先选择客户和影片', 'error');
                return;
            }
            ordering.value = true;
            try {
                const r = await DA.apiPost('/data/biz/employee/orders', {
                    customer_id: Number(orderSelCustomer.value.customer_id),
                    film_id: Number(orderSelFilm.value.film_id),
                });
                if (r && r.code === 200) {
                    const d = r.data;
                    DA.toast(`开单成功：${d.customer_name} 租《${d.film_title}》 $${d.amount}`, 'success');
                    orderVisible.value = false;
                    await refreshWorkbench();
                    if (wbTab.value === 'films' || wbTab.value === 'customers') {
                        if (wbTab.value === 'films') await loadWorkbenchFilms(wbFilms.value.page);
                        if (wbTab.value === 'customers') await loadWorkbenchCustomers(wbCustomers.value.page);
                    }
                } else {
                    DA.toast((r && r.msg) || '开单失败', 'error');
                }
            } catch (e) { DA.toast(e.message || '开单失败', 'error'); }
            finally { ordering.value = false; }
        };
        const openRegister = () => {
            regVisible.value = true;
            regName.value = orderCustomerKw.value.trim() || '';
            regPhone.value = '';
            regCity.value = '上海市';
        };
        const submitRegister = async () => {
            if (!regName.value.trim() || !regPhone.value.trim()) {
                DA.toast('请填写客户姓名和 11 位手机号', 'error');
                return;
            }
            regSaving.value = true;
            try {
                const r = await DA.apiPost('/data/biz/employee/customers', {
                    name: regName.value.trim(),
                    phone: regPhone.value.trim(),
                    city: regCity.value,
                });
                if (r && r.code === 200) {
                    const d = r.data;
                    DA.toast(`客户「${d.name}」登记成功（${d.existed ? '已存在，直接选中' : '已自动建档'}）`, 'success');
                    orderSelCustomer.value = d;
                    orderCustomerList.value = [];
                    orderCustomerKw.value = '';
                    regVisible.value = false;
                } else {
                    DA.toast((r && r.msg) || '登记失败', 'error');
                }
            } catch (e) { DA.toast(e.message || '登记失败', 'error'); }
            finally { regSaving.value = false; }
        };
        const markReturn = async (rentalId) => {
            showConfirm('确认登记归还该租赁单吗？归还时间将记为当前时间。', async () => {
                try {
                    const r = await DA.apiPut(`/data/biz/employee/orders/${rentalId}/return`, {});
                    if (r && r.code === 200) {
                        DA.toast('归还登记成功', 'success');
                        await refreshWorkbench();
                    } else {
                        DA.toast((r && r.msg) || '归还失败', 'error');
                    }
                } catch (e) { DA.toast(e.message || '归还失败', 'error'); }
            });
        };
        const tagClass = (tag) => ({ '常客': 'da-badge-on', '活跃': 'da-badge-info', '待唤醒': 'da-badge-off', '普通': 'da-badge-gray' }[tag] || '');
        const orderStatusClass = (s) => {
            if (!s) return '';
            if (s === '已归还') return 'da-badge-on';
            if (s === '已作废') return 'da-badge-gray';
            if (s === '在租中') return 'da-badge-info';
            return 'da-badge-off';
        };
        const avatarChar = (name) => (name ? String(name).charAt(0) : '?');

        // ===== MANAGER CONSOLE（经理经营台 · 6 导航页） =====
        const isManager = ref(false);
        const mgrScopes = ref(null);            // { root: {id,name}, children: [{id,name,children:[...]}] }
        const mgrSelDept = ref(0);              // 0 = 根（大区）
        const mgrPeriod = ref('month');
        const mgrOverview = ref(null);          // { scopeName, scopeDepts, kpi, trend14d, hotFilms, staffRank, todayBrief, categoryRank, stockHealth }
        const mgrTab = ref('t1');               // t1 经营总览 | t2 下属对比 | t3 员工表现 | t4 订单 | t5 客户价值 | t6 影片目录
        const mgrCompare = ref({ departments: [], scopeDeptId: 0 });
        const mgrStaffRank = ref({ staff: [] });
        const mgrOrders = ref({ orders: [], total: 0, page: 1 });
        const mgrOrdersStatus = ref('all');     // all/overdue/active/returned/cancelled
        const mgrOrdersDate = ref('');          // '' = 全部
        const mgrDaily = ref(null);             // { summary, byStaff }
        const mgrCustomers = ref({ customers: [], total: 0, page: 1 });
        const mgrFilms = ref({ films: [], total: 0, page: 1, keyword: '' });

        // 当前 scope 是否有直属子部门（销售部 scope 隐藏 T2）
        const mgrHasChildren = computed(() => {
            if (!mgrScopes.value) return false;
            if (mgrSelDept.value === 0) return (mgrScopes.value.children || []).length > 0;
            const c = (mgrScopes.value.children || []).find(x => Number(x.id) === Number(mgrSelDept.value));
            return c ? (c.children || []).length > 0 : false;
        });
        const mgrScopeParams = () => {
            const params = {};
            if (mgrSelDept.value > 0) params.deptId = mgrSelDept.value;
            return params;
        };

        const loadManagerScopes = async () => {
            try {
                const r = await DA.apiGet('/data/biz/manager/scopes');
                if (r && r.code === 200) mgrScopes.value = r.data;
            } catch (e) { console.error('scopes fail', e); }
        };
        const loadManagerOverview = async () => {
            try {
                const params = Object.assign({ period: mgrPeriod.value }, mgrScopeParams());
                const r = await DA.apiGet('/data/biz/manager/overview', params);
                if (r && r.code === 200) mgrOverview.value = r.data;
            } catch (e) { console.error('mgr overview fail', e); }
        };
        const loadManagerCompare = async () => {
            try {
                const params = Object.assign({ period: mgrPeriod.value }, mgrScopeParams());
                const r = await DA.apiGet('/data/biz/manager/subordinate-compare', params);
                if (r && r.code === 200) mgrCompare.value = r.data || { departments: [], scopeDeptId: 0 };
            } catch (e) { console.error('mgr compare fail', e); }
        };
        const loadManagerStaffRank = async () => {
            try {
                const params = Object.assign({ period: mgrPeriod.value }, mgrScopeParams());
                const r = await DA.apiGet('/data/biz/manager/staff-rank', params);
                if (r && r.code === 200) mgrStaffRank.value = r.data || { staff: [] };
            } catch (e) { console.error('mgr staff rank fail', e); }
        };
        const loadManagerOrders = async (page = 1) => {
            try {
                const params = Object.assign({ page, size: 15 }, mgrScopeParams());
                if (mgrOrdersStatus.value !== 'all') params.status = mgrOrdersStatus.value;
                if (mgrOrdersDate.value) params.date = mgrOrdersDate.value;
                const r = await DA.apiGet('/data/biz/manager/orders', params);
                if (r && r.code === 200) {
                    mgrOrders.value = { orders: r.data.orders || [], total: Number(r.data.total) || 0, page };
                }
            } catch (e) { console.error('mgr orders fail', e); }
        };
        const onMgrOrdersFilter = async () => { await loadManagerOrders(1); };
        const loadManagerDaily = async () => {
            try {
                const params = mgrScopeParams();
                if (mgrOrdersDate.value) params.date = mgrOrdersDate.value;
                const r = await DA.apiGet('/data/biz/manager/orders/daily', params);
                if (r && r.code === 200) mgrDaily.value = r.data;
            } catch (e) { console.error('mgr daily fail', e); }
        };
        const onMgrDateChange = async () => {
            await Promise.all([loadManagerDaily(), loadManagerOrders(1)]);
        };
        const loadManagerCustomers = async (page = 1) => {
            try {
                const params = Object.assign({ page, size: 15 }, mgrScopeParams());
                const r = await DA.apiGet('/data/biz/manager/customers', params);
                if (r && r.code === 200) {
                    mgrCustomers.value = { customers: r.data.customers || [], total: Number(r.data.total) || 0, page };
                }
            } catch (e) { console.error('mgr customers fail', e); }
        };
        const loadManagerFilms = async (page = 1) => {
            try {
                const params = Object.assign({ page, size: 15 }, mgrScopeParams());
                if (mgrFilms.value.keyword) params.keyword = mgrFilms.value.keyword;
                const r = await DA.apiGet('/data/biz/manager/films/catalog', params);
                if (r && r.code === 200) {
                    mgrFilms.value = { films: r.data.films || [], total: Number(r.data.total) || 0, page, keyword: mgrFilms.value.keyword };
                }
            } catch (e) { console.error('mgr films fail', e); }
        };
        const searchMgrCatalog = async () => {
            mgrFilms.value.page = 1;
            await loadManagerFilms(1);
        };
        const switchMgrTab = async (key) => {
            mgrTab.value = key;
            if (key === 't2' && !mgrCompare.value.departments.length) await loadManagerCompare();
            if (key === 't3' && !mgrStaffRank.value.staff.length) await loadManagerStaffRank();
            if (key === 't4' && !mgrOrders.value.orders.length) {
                await Promise.all([loadManagerOrders(1), loadManagerDaily()]);
            }
            if (key === 't5' && !mgrCustomers.value.customers.length) await loadManagerCustomers(1);
            if (key === 't6' && !mgrFilms.value.films.length) await loadManagerFilms(1);
        };
        const refreshManager = async () => {
            const jobs = [loadManagerOverview()];
            if (mgrTab.value === 't2') jobs.push(loadManagerCompare());
            if (mgrTab.value === 't3') jobs.push(loadManagerStaffRank());
            if (mgrTab.value === 't4') { jobs.push(loadManagerOrders(mgrOrders.value.page || 1)); jobs.push(loadManagerDaily()); }
            if (mgrTab.value === 't5') jobs.push(loadManagerCustomers(mgrCustomers.value.page || 1));
            if (mgrTab.value === 't6') jobs.push(loadManagerFilms(mgrFilms.value.page || 1));
            await Promise.all(jobs);
        };
        const onManagerScopeChange = async () => {
            mgrCompare.value = { departments: [], scopeDeptId: 0 };
            mgrStaffRank.value = { staff: [] };
            mgrOrders.value = { orders: [], total: 0, page: 1 };
            mgrDaily.value = null;
            mgrCustomers.value = { customers: [], total: 0, page: 1 };
            mgrFilms.value = { films: [], total: 0, page: 1, keyword: '' };
            if (!mgrHasChildren.value && mgrTab.value === 't2') mgrTab.value = 't1';
            await refreshManager();
        };
        const onManagerPeriodChange = async () => { await refreshManager(); };
        const momCls = (v) => v > 0 ? 'da-trend-up' : (v < 0 ? 'da-trend-down' : '');
        const mgrTrendMax = computed(() => {
            if (!mgrOverview.value || !mgrOverview.value.trend14d) return 1;
            let max = 1;
            mgrOverview.value.trend14d.forEach(d => { const v = Number(d.n); if (v > max) max = v; });
            return max;
        });
        const mgrBarHeight = (v) => v ? Math.max(2, (Number(v) / mgrTrendMax.value) * 100) : 2;
        const stockFlagCls = (flag) => ({ '热销': 'da-badge-on', '滞销': 'da-badge-off', '缺货': 'da-badge-gray', '正常': 'da-badge-info' }[flag] || '');

        // T3 员工明细弹窗
        const staffDetailVisible = ref(false);
        const staffDetail = ref(null);
        const openStaffDetail = async (userId) => {
            try {
                const r = await DA.apiGet(`/data/biz/manager/staff/${userId}/detail`, mgrScopeParams());
                if (r && r.code === 200) {
                    staffDetail.value = r.data;
                    staffDetailVisible.value = true;
                } else {
                    DA.toast((r && r.msg) || '加载员工明细失败', 'error');
                }
            } catch (e) { console.error('staff detail fail', e); }
        };
        const staffTrendMax = computed(() => {
            if (!staffDetail.value || !staffDetail.value.trend14d) return 1;
            let max = 1;
            staffDetail.value.trend14d.forEach(d => { const v = Number(d.n); if (v > max) max = v; });
            return max;
        });

        // T4 经理兜底作废（原因下拉必填）
        const mgrCancelVisible = ref(false);
        const mgrCancelRentalId = ref(null);
        const mgrCancelReason = ref('');
        const mgrCancelling = ref(false);
        const MGR_CANCEL_REASONS = ['选错客户', '选错影片', '重复开单', '金额错误', '其他'];
        const openMgrCancel = (rentalId) => {
            mgrCancelRentalId.value = rentalId;
            mgrCancelReason.value = '';
            mgrCancelVisible.value = true;
        };
        const submitMgrCancel = async () => {
            if (!mgrCancelReason.value) {
                DA.toast('请选择作废原因', 'error');
                return;
            }
            mgrCancelling.value = true;
            try {
                const r = await DA.apiPut(`/data/biz/manager/orders/${mgrCancelRentalId.value}/cancel`, { reason: mgrCancelReason.value });
                if (r && r.code === 200) {
                    DA.toast('订单已作废（经理兜底）', 'success');
                    mgrCancelVisible.value = false;
                    await refreshManager();
                } else {
                    DA.toast((r && r.msg) || '作废失败', 'error');
                }
            } catch (e) { DA.toast(e.message || '作废失败', 'error'); }
            finally { mgrCancelling.value = false; }
        };

        // T5 客户详情弹窗（复用员工详情结构，scope 口径接口）
        const mgrCustomerDetailVisible = ref(false);
        const mgrCustomerDetail = ref(null);
        const openMgrCustomerDetail = async (customerId) => {
            try {
                const r = await DA.apiGet(`/data/biz/manager/customers/${customerId}/detail`, mgrScopeParams());
                if (r && r.code === 200) {
                    mgrCustomerDetail.value = r.data;
                    mgrCustomerDetailVisible.value = true;
                } else {
                    DA.toast((r && r.msg) || '加载客户详情失败', 'error');
                }
            } catch (e) { console.error('mgr customer detail fail', e); }
        };

        // T6 影片卡片弹窗
        const mgrFilmCardVisible = ref(false);
        const mgrFilmCard = ref(null);
        const openMgrFilmCard = async (filmId) => {
            try {
                const r = await DA.apiGet(`/data/biz/manager/films/${filmId}/card`);
                if (r && r.code === 200) {
                    mgrFilmCard.value = r.data;
                    mgrFilmCardVisible.value = true;
                } else {
                    DA.toast((r && r.msg) || '加载影片卡片失败', 'error');
                }
            } catch (e) { console.error('mgr film card fail', e); }
        };

        // ===== 角色组织瘦身（2026-12-17）：分析师分析台/市场选品台随角色删除，
        // 对比矩阵与分类排行并入经理经营台（managerOverview）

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
            isManager.value = !isAdmin.value && Array.isArray(user.roles)
                && user.roles.some(r => r && r.code === 'manager');
            if (isAdmin.value) loadScopeRefs();
            await loadOverview();
            await loadTables();
            if (isEmployee.value) await refreshWorkbench();
            if (isManager.value) {
                await loadManagerScopes();
                await refreshManager();
            }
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
            scopeRefs, importResult,
            wb, wbTasks, wbTab, wbTabBadge, switchWbTab, wbOrders, wbCustomers, wbFilms, wbLoading,
            refreshWorkbench, loadWorkbenchOrders, loadWorkbenchCustomers, loadWorkbenchFilms, searchCatalog, tagClass,
            orderDetailVisible, orderDetail, openOrderDetail, cancelMyOrder,
            customerDetailVisible, customerDetail, openCustomerDetail,
            filmCardVisible, filmCard, openFilmCard,
            orderVisible, orderCustomerKw, orderCustomerList, orderSelCustomer,
            orderFilmKw, orderFilmList, orderSelFilm, ordering,
            regVisible, regName, regPhone, regCity, regSaving, REG_CITIES,
            searchOrderCustomers, searchOrderFilms, openOrder, submitOrder, openRegister, submitRegister, markReturn,
            orderStatusClass, avatarChar,
            isManager, mgrScopes, mgrSelDept, mgrPeriod, mgrOverview, mgrTab, mgrHasChildren,
            mgrCompare, mgrStaffRank, mgrOrders, mgrOrdersStatus, mgrOrdersDate, mgrDaily, mgrCustomers, mgrFilms,
            switchMgrTab, refreshManager, loadManagerOrders, loadManagerCustomers, loadManagerFilms,
            onManagerScopeChange, onManagerPeriodChange, momCls, mgrTrendMax, mgrBarHeight, stockFlagCls,
            onMgrOrdersFilter, onMgrDateChange, searchMgrCatalog,
            staffDetailVisible, staffDetail, openStaffDetail, staffTrendMax,
            mgrCancelVisible, mgrCancelRentalId, mgrCancelReason, mgrCancelling, MGR_CANCEL_REASONS, openMgrCancel, submitMgrCancel,
            mgrCustomerDetailVisible, mgrCustomerDetail, openMgrCustomerDetail,
            mgrFilmCardVisible, mgrFilmCard, openMgrFilmCard
        };
    }
}).mount('#da-data-app');