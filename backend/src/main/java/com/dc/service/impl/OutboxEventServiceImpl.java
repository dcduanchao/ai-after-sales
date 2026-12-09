package com.dc.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.dc.entity.OutboxEvent;
import com.dc.service.OutboxEventService;
import com.dc.mapper.OutboxEventMapper;
import org.springframework.stereotype.Service;

/**
* @author duan
* @description 针对表【outbox_event(事务 Outbox 事件)】的数据库操作Service实现
* @createDate 2026-12-09 17:29:52
*/
@Service
public class OutboxEventServiceImpl extends ServiceImpl<OutboxEventMapper, OutboxEvent>
    implements OutboxEventService{

}




