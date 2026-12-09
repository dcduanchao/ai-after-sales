package com.dc.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.dc.entity.AuditLog;
import com.dc.service.AuditLogService;
import com.dc.mapper.AuditLogMapper;
import org.springframework.stereotype.Service;

/**
* @author duan
* @description 针对表【audit_log(售后状态审计)】的数据库操作Service实现
* @createDate 2026-12-09 17:29:52
*/
@Service
public class AuditLogServiceImpl extends ServiceImpl<AuditLogMapper, AuditLog>
    implements AuditLogService{

}




