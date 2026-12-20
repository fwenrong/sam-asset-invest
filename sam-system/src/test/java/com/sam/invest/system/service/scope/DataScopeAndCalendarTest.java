package com.sam.invest.system.service.scope;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.system.dal.dataobject.FinLedgerBookDO;
import com.sam.invest.system.dal.dataobject.SysRoleDO;
import com.sam.invest.system.dal.dataobject.SysUserDO;
import com.sam.invest.system.dal.dataobject.SysUserRoleDO;
import com.sam.invest.system.dal.dataobject.TradeCalendarDO;
import com.sam.invest.system.dal.mysql.FinLedgerBookMapper;
import com.sam.invest.system.dal.mysql.SysRoleMapper;
import com.sam.invest.system.dal.mysql.SysUserMapper;
import com.sam.invest.system.dal.mysql.SysUserRoleMapper;
import com.sam.invest.system.dal.mysql.TradeCalendarMapper;
import com.sam.invest.system.dal.mysql.TradeCalendarSyncLogMapper;
import com.sam.invest.system.enums.ErrorCodeConstants;
import com.sam.invest.system.service.calendar.TradeCalendarServiceImpl;
import com.sam.invest.system.service.manager.SystemAdminManager;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

class DataScopeAndCalendarTest {

    @BeforeAll
    static void initMybatisPlusCache() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, SysUserRoleDO.class);
        TableInfoHelper.initTableInfo(assistant, SysRoleDO.class);
        TableInfoHelper.initTableInfo(assistant, SysUserDO.class);
        TableInfoHelper.initTableInfo(assistant, FinLedgerBookDO.class);
        TableInfoHelper.initTableInfo(assistant, TradeCalendarDO.class);
    }

    @Test
    void dataScopeMergesMultipleRolesAndEnforcesBookOrgAndProductIsolation() {
        SysUserMapper userMapper = mock(SysUserMapper.class);
        SysUserRoleMapper userRoleMapper = mock(SysUserRoleMapper.class);
        SysRoleMapper roleMapper = mock(SysRoleMapper.class);
        FinLedgerBookMapper bookMapper = mock(FinLedgerBookMapper.class);

        SysUserDO user = new SysUserDO();
        user.setId(12L);
        user.setUsername("sh_ops");
        user.setOrgCode("sh_corp");
        when(userMapper.selectById(12L)).thenReturn(user);

        FinLedgerBookDO shBook = new FinLedgerBookDO();
        shBook.setBookCode("BOOK-SH");
        when(bookMapper.selectActiveByOrgCode("SH_CORP")).thenReturn(shBook);

        SysUserRoleDO ur1 = new SysUserRoleDO();
        ur1.setUserId(12L);
        ur1.setRoleId(101L);
        SysUserRoleDO ur2 = new SysUserRoleDO();
        ur2.setUserId(12L);
        ur2.setRoleId(102L);
        when(userRoleMapper.selectList(any())).thenReturn(List.of(ur1, ur2));

        SysRoleDO rSelf = new SysRoleDO();
        rSelf.setId(101L);
        rSelf.setCode("viewer");
        rSelf.setDataScope("SELF");
        rSelf.setScopeProductTypes("2");
        rSelf.setScopeBookCodes("BOOK-SH");

        SysRoleDO rOrg = new SysRoleDO();
        rOrg.setId(102L);
        rOrg.setCode("sh_trader");
        rOrg.setDataScope("ORG");
        rOrg.setScopeProductTypes("3");
        rOrg.setScopeBookCodes("BOOK-SH,BOOK-SZ");
        when(roleMapper.selectList(any())).thenReturn(List.of(rSelf, rOrg));

        DataScopeServiceImpl svc = new DataScopeServiceImpl(userMapper, userRoleMapper, roleMapper, bookMapper);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::isLogin).thenReturn(true);
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(12L);

            DataScopeInfo scope = svc.getCurrentUserScope();
            assertEquals("ORG", scope.getDataScope());
            assertEquals("SH_CORP", scope.getOrgCode());
            assertEquals("BOOK-SH", scope.getBookCode());
            assertEquals(Set.of(2, 3), scope.getAllowedProductTypes());
            assertEquals(Set.of("BOOK-SH", "BOOK-SZ"), scope.getAllowedBookCodes());

            // Allowed checks
            svc.checkOrgAndOwner("SH_CORP", 99L); // ORG scope allows any owner within SH_CORP
            svc.checkProduct("SH_CORP", 2);
            svc.checkBook("BOOK-SZ");
            assertEquals("BOOK-SZ", svc.resolveBookForWrite("book-sz", "SH_CORP"));

            // Forbidden cross-org / cross-product / cross-book checks
            ServiceException orgEx = assertThrows(ServiceException.class, () -> svc.checkOrg("HQ"));
            assertEquals(ErrorCodeConstants.DATA_SCOPE_FORBIDDEN.getCode(), orgEx.getCode());
            assertThrows(ServiceException.class, () -> svc.checkProductType(0));
            assertThrows(ServiceException.class, () -> svc.checkBook("BOOK-HQ"));

            // Role with dataScope=ALL and explicit scopeBookCodes preserves book restriction
            rOrg.setDataScope("ALL");
            rOrg.setScopeBookCodes("BOOK-SH,BOOK-SZ");
            rSelf.setScopeBookCodes("BOOK-SH");
            DataScopeInfo allOrgRestrictedBook = svc.getCurrentUserScope();
            assertEquals("ALL", allOrgRestrictedBook.getDataScope());
            assertTrue(allOrgRestrictedBook.isBookRestricted());
            assertEquals(Set.of("BOOK-SH", "BOOK-SZ"), allOrgRestrictedBook.getAllowedBookCodes());
        }
    }

    @SuppressWarnings("unchecked")
    @Test
    void tradeCalendarHandlesCutoffRolloverAndHolidaySkip() {
        TradeCalendarMapper calMapper = mock(TradeCalendarMapper.class);
        TradeCalendarSyncLogMapper logMapper = mock(TradeCalendarSyncLogMapper.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(any())).thenReturn("v1");
        SystemAdminManager adminManager = mock(SystemAdminManager.class);

        LocalDate thu = LocalDate.of(2026, 12, 17);
        LocalDate fri = LocalDate.of(2026, 12, 18); // suppose Friday is holiday
        LocalDate mon = LocalDate.of(2026, 12, 21);

        TradeCalendarDO dThu = new TradeCalendarDO();
        dThu.setCalDate(thu);
        dThu.setCalYear(2026);
        dThu.setIsTrading(1);

        TradeCalendarDO dFri = new TradeCalendarDO();
        dFri.setCalDate(fri);
        dFri.setCalYear(2026);
        dFri.setIsTrading(0);

        TradeCalendarDO dMon = new TradeCalendarDO();
        dMon.setCalDate(mon);
        dMon.setCalYear(2026);
        dMon.setIsTrading(1);

        when(calMapper.selectList(any())).thenReturn(List.of(dThu, dFri, dMon));

        TradeCalendarServiceImpl calSvc = new TradeCalendarServiceImpl(calMapper, logMapper, redis, adminManager);
        ReflectionTestUtils.setField(calSvc, "cutOffTime", "15:00");

        assertTrue(calSvc.isTradingDay(thu));
        assertFalse(calSvc.isTradingDay(fri));
        // Before 15:00 on trading Thursday -> same day Thursday
        assertEquals(thu, calSvc.resolveApplyDate(thu, LocalDateTime.of(2026, 12, 17, 14, 59)));
        // At/after 15:00 on Thursday -> rolls over Friday holiday + weekend directly to Monday
        assertEquals(mon, calSvc.resolveApplyDate(thu, LocalDateTime.of(2026, 12, 17, 15, 0)));
        // Submitted on non-trading Friday 16:00 -> next trading day Monday
        assertEquals(mon, calSvc.resolveApplyDate(fri, LocalDateTime.of(2026, 12, 18, 16, 0)));
    }

    @Test
    void deriveTradingDaysExcludesStatutoryHolidaysAndWeekendMakeups() {
        TradeCalendarMapper calMapper = mock(TradeCalendarMapper.class);
        TradeCalendarSyncLogMapper logMapper = mock(TradeCalendarSyncLogMapper.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        SystemAdminManager adminManager = mock(SystemAdminManager.class);
        TradeCalendarServiceImpl calSvc = new TradeCalendarServiceImpl(calMapper, logMapper, redis, adminManager);

        // 2027-01-01 (Fri, 元旦 off), 2027-01-31 (Sun, 春节调休补班 isOffDay=false -> still closed for securities)
        String holidayCnJson = """
                {
                  "year": 2027,
                  "days": [
                    { "name": "元旦", "date": "2027-01-01", "isOffDay": true },
                    { "name": "春节", "date": "2027-01-31", "isOffDay": false }
                  ]
                }
                """;
        var outcome = ReflectionTestUtils.invokeMethod(calSvc, "parseHolidayCnPayload", 2027, holidayCnJson);
        assertTrue(outcome != null);
        @SuppressWarnings("unchecked")
        var openDays = (java.util.Map<LocalDate, ?>) ReflectionTestUtils.invokeMethod(outcome, "openDays");
        assertTrue(openDays != null);
        assertFalse(openDays.containsKey(LocalDate.of(2027, 1, 1)));
        assertFalse(openDays.containsKey(LocalDate.of(2027, 1, 31)));
        assertTrue(openDays.containsKey(LocalDate.of(2027, 1, 4)));
        assertTrue(openDays.containsKey(LocalDate.of(2027, 12, 31)));
    }
}
