package com.haoz.openwork.den.module.bi.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.bi.domain.entity.BiDatasourceEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 只读业务数据源 DAO（显式 JSONB 与原生 BOOLEAN 操作）。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Mapper
public interface BiDatasourceDao extends BaseMapper<BiDatasourceEntity> {

    @Select("""
            INSERT INTO knowledge.bi_datasource (
                ds_no, organization_id, name, db_type, jdbc_url, username, password_enc,
                schema_snapshot_json, status, create_user_id, create_user_name, update_user_id, update_user_name, deleted_flag
            ) VALUES (
                #{d.dsNo}, #{d.organizationId}, #{d.name}, #{d.dbType}, #{d.jdbcUrl}, #{d.username}, #{d.passwordEnc},
                CAST(#{d.schemaSnapshotJson} AS jsonb), #{d.status},
                #{d.createUserId}, #{d.createUserName}, #{d.updateUserId}, #{d.updateUserName}, FALSE
            )
            RETURNING id
            """)
    Long insertDatasource(@Param("d") BiDatasourceEntity ds);

    @Update("""
            UPDATE knowledge.bi_datasource
            SET name = #{d.name},
                db_type = #{d.dbType},
                jdbc_url = #{d.jdbcUrl},
                username = #{d.username},
                password_enc = #{d.passwordEnc},
                status = #{d.status},
                update_user_id = #{d.updateUserId},
                update_user_name = #{d.updateUserName},
                update_time = CURRENT_TIMESTAMP
            WHERE id = #{d.id}
            """)
    int updateDatasource(@Param("d") BiDatasourceEntity ds);

    @Update("""
            UPDATE knowledge.bi_datasource
            SET schema_snapshot_json = CAST(#{schemaJson} AS jsonb),
                last_synced_at = CURRENT_TIMESTAMP,
                update_time = CURRENT_TIMESTAMP
            WHERE id = #{id}
            """)
    int updateSchemaSnapshot(@Param("id") Long id, @Param("schemaJson") String schemaJson);

    @Update("""
            UPDATE knowledge.bi_datasource
            SET deleted_flag = TRUE,
                status = 'disabled',
                update_user_id = #{actorId},
                update_user_name = #{actorName},
                update_time = CURRENT_TIMESTAMP
            WHERE id = #{id} AND organization_id = #{organizationId}
            """)
    int softDeleteDatasource(
            @Param("organizationId") String organizationId,
            @Param("id") Long id,
            @Param("actorId") String actorId,
            @Param("actorName") String actorName);
}
