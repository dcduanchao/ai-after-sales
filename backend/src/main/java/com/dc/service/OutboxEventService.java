package com.dc.service;

import com.dc.entity.OutboxEvent;
import com.baomidou.mybatisplus.extension.service.IService;

/**
* @author duan
* @description 针对表【outbox_event(事务 Outbox 事件)】的数据库操作Service
* @createDate 2026-12-09 17:29:52
*/
public interface OutboxEventService extends IService<OutboxEvent> {

}
