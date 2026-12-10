package com.dc.mapper;

import com.dc.entity.Refund;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import org.apache.ibatis.annotations.*;

/**
* @author duan
* @description 针对表【refund(退款记录)】的数据库操作Mapper
* @createDate 2026-12-09 17:29:52
* @Entity com.dc.entity.Refund
*/
public interface RefundMapper extends BaseMapper<Refund> {
    record Instruction(String refundNo, long amount, String currency, String caseStatus) { }

    @Select("""
            SELECT r.refund_no,c.amount_minor,c.currency,c.status
            FROM refund r JOIN after_sale_case c ON c.id=r.case_id WHERE c.id=#{id}
            """)
    Instruction instruction(@Param("id") long id);

    @Update("UPDATE refund SET status='SUCCEEDED',gateway_reference=#{ref},last_error=NULL WHERE case_id=#{id}")
    void succeeded(@Param("id") long id, @Param("ref") String reference);

    @Update("UPDATE refund SET status='REVIEW',last_error=#{code} WHERE case_id=#{id}")
    void review(@Param("id") long id, @Param("code") String code);

    @Update("UPDATE refund SET last_error=#{code} WHERE case_id=#{id} AND status='PENDING'")
    void lastError(@Param("id") long id, @Param("code") String code);
}
