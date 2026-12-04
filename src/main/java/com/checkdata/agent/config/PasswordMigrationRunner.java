package com.checkdata.agent.config;

import com.checkdata.agent.common.crypto.PasswordCrypto;
import com.checkdata.agent.sys.entity.SysUser;
import com.checkdata.agent.sys.mapper.SysUserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.List;

@Slf4j
@Component
@Order(100)
@RequiredArgsConstructor
public class PasswordMigrationRunner implements CommandLineRunner {

    private final SysUserMapper sysUserMapper;

    @Override
    public void run(String... args) {
        List<SysUser> all = sysUserMapper.selectList(null);
        int migrated = 0;
        for (SysUser user : all) {
            String stored = user.getPassword();
            if (stored == null || stored.isBlank() || PasswordCrypto.isEncoded(stored)) {
                continue;
            }
            SysUser update = new SysUser();
            update.setId(user.getId());
            update.setPassword(stored);
            sysUserMapper.updateById(update);
            migrated++;
            log.info("迁移密码加密: userId={}, username={}", user.getId(), user.getUsername());
        }
        if (migrated > 0) {
            log.warn("密码加密迁移完成: 共 {} 个明文密码已加密", migrated);
        } else {
            log.info("密码加密迁移检查: 全部已是 BCrypt 哈希，无需迁移");
        }
    }
}