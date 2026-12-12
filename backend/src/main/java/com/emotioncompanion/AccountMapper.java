package com.emotioncompanion;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

@Mapper
interface AccountMapper extends BaseMapper<AccountMapper.Account> {
    @TableName("app_user")
    record Account(@TableId(type = IdType.INPUT) String id, String username, String passwordHash) {}

    @Select("SELECT id, username, password_hash FROM app_user WHERE username = #{username}")
    Account findByUsername(String username);

    @Select("SELECT id, username, password_hash FROM app_user WHERE id = #{id} FOR UPDATE")
    Account lockById(String id);

    @Select("SELECT EXISTS (SELECT 1 FROM app_user WHERE id = #{id})")
    boolean active(String id);
}
