package com.dc.mapper;

import com.dc.entity.IdempotencyRecord;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import org.apache.ibatis.annotations.*;

/**
* @author duan
* @description 针对表【idempotency_record(接口幂等记录)】的数据库操作Mapper
* @createDate 2026-12-09 17:29:52
* @Entity com.dc.entity.IdempotencyRecord
*/
public interface IdempotencyRecordMapper extends BaseMapper<IdempotencyRecord> {
    @Insert("""
            INSERT INTO idempotency_record(actor_id,operation_name,request_key,request_hash)
            VALUES (#{actor},'SUBMIT',#{key},#{hash}) ON DUPLICATE KEY UPDATE request_key=request_key
            """)
    void reserve(@Param("actor") long actor, @Param("key") String key, @Param("hash") String hash);

    @Select("""
            SELECT id,request_hash,case_id FROM idempotency_record
            WHERE actor_id=#{actor} AND operation_name='SUBMIT' AND request_key=#{key} FOR UPDATE
            """)
    IdempotencyRecord lockIdempotency(@Param("actor") long actor, @Param("key") String key);
}
