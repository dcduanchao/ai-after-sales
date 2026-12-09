package com.dc.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.dc.entity.AppUser;
import com.dc.service.AppUserService;
import com.dc.mapper.AppUserMapper;
import org.springframework.stereotype.Service;

/**
* @author duan
* @description 针对表【app_user(系统用户)】的数据库操作Service实现
* @createDate 2026-12-09 17:29:52
*/
@Service
public class AppUserServiceImpl extends ServiceImpl<AppUserMapper, AppUser>
    implements AppUserService{

}




