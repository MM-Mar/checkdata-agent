package com.checkdata.agent.sys.controller;

import cn.dev33.satoken.stp.StpUtil;
import com.checkdata.agent.common.R;
import com.checkdata.agent.common.audit.AuditLog;
import com.checkdata.agent.sys.dto.UserProfileVO;
import com.checkdata.agent.sys.entity.SysUserProfile;
import com.checkdata.agent.sys.mapper.SysUserProfileMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Slf4j
@RestController
@RequestMapping("/sys/profile")
@RequiredArgsConstructor
public class UserProfileController {

    private final SysUserProfileMapper profileMapper;

    @GetMapping("/me")
    public R<UserProfileVO> me() {
        Long userId = StpUtil.getLoginIdAsLong();
        SysUserProfile entity = profileMapper.selectOne(
                new LambdaQueryWrapper<SysUserProfile>().eq(SysUserProfile::getUserId, userId));
        return R.ok(toVO(entity));
    }

    @AuditLog(module = "profile", action = "updateSelf")
    @PutMapping("/me")
    public R<UserProfileVO> updateMe(@RequestBody UserProfileVO form) {
        Long userId = StpUtil.getLoginIdAsLong();
        upsertProfile(userId, form);
        SysUserProfile entity = profileMapper.selectOne(
                new LambdaQueryWrapper<SysUserProfile>().eq(SysUserProfile::getUserId, userId));
        return R.ok("个人档案已更新", toVO(entity));
    }

    private UserProfileVO toVO(SysUserProfile entity) {
        if (entity == null) return new UserProfileVO();
        UserProfileVO vo = new UserProfileVO();
        BeanUtils.copyProperties(entity, vo);
        return vo;
    }

    private void upsertProfile(Long userId, UserProfileVO form) {
        if (form == null) return;
        SysUserProfile existing = profileMapper.selectOne(
                new LambdaQueryWrapper<SysUserProfile>().eq(SysUserProfile::getUserId, userId));
        if (existing == null) {
            SysUserProfile e = new SysUserProfile();
            e.setUserId(userId);
            e.setRealName(nvl(form.getRealName()));
            e.setIdCard(nvl(form.getIdCard()));
            e.setAge(form.getAge());
            e.setEducation(nvl(form.getEducation()));
            e.setHomeAddress(nvl(form.getHomeAddress()));
            profileMapper.insert(e);
        } else {
            SysUserProfile u = new SysUserProfile();
            u.setId(existing.getId());
            u.setRealName(form.getRealName() != null ? form.getRealName() : existing.getRealName());
            u.setIdCard(form.getIdCard() != null ? form.getIdCard() : existing.getIdCard());
            u.setAge(form.getAge() != null ? form.getAge() : existing.getAge());
            u.setEducation(form.getEducation() != null ? form.getEducation() : existing.getEducation());
            u.setHomeAddress(form.getHomeAddress() != null ? form.getHomeAddress() : existing.getHomeAddress());
            profileMapper.updateById(u);
        }
    }

    private static String nvl(String s) {
        return s == null ? "" : s;
    }
}