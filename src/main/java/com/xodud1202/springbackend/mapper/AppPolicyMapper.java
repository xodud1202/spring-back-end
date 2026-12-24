package com.xodud1202.springbackend.mapper;

import com.xodud1202.springbackend.domain.appcatalog.AppPolicyDocument;
import org.apache.ibatis.annotations.*;

import java.util.List;

/** eshop.APP_POLICY 접근을 담당합니다. */
@Mapper
public interface AppPolicyMapper {
    String COLUMNS = "P.APP_ID AS appId, A.APP_NAME AS appName, "
        + "P.DOCUMENT_TYPE AS documentType, P.TITLE, P.CONTENT, P.UPDATED_AT AS updatedAt";
    String FROM = " FROM eshop.APP_POLICY P INNER JOIN eshop.APP_CATALOG A ON A.APP_ID = P.APP_ID";

    @Select({"<script>", "SELECT " + COLUMNS + FROM,
        "<if test='appId != null'> WHERE P.APP_ID = #{appId} </if>",
        "ORDER BY A.SORT_ORDER, P.APP_ID, P.DOCUMENT_TYPE", "</script>"})
    List<AppPolicyDocument> list(@Param("appId") Long appId);

    @Select("SELECT " + COLUMNS + FROM + " WHERE P.APP_ID = #{appId} AND P.DOCUMENT_TYPE = #{documentType}")
    AppPolicyDocument find(@Param("appId") Long appId, @Param("documentType") String documentType);

    // 공개 카탈로그 링크 생성에는 제목이나 본문이 필요하지 않습니다.
    @Select("SELECT P.APP_ID AS appId, P.DOCUMENT_TYPE AS documentType" + FROM + " WHERE A.DISPLAY_YN = 'Y'")
    List<AppPolicyDocument> listPublicKeys();

    @Insert("INSERT INTO eshop.APP_POLICY (APP_ID, DOCUMENT_TYPE, TITLE, CONTENT) VALUES "
        + "(#{appId}, #{documentType}, #{title}, #{content})")
    void insert(AppPolicyDocument document);

    @Update("UPDATE eshop.APP_POLICY SET TITLE = #{title}, CONTENT = #{content}, "
        + "UPDATED_AT = CURRENT_TIMESTAMP WHERE APP_ID = #{appId} AND DOCUMENT_TYPE = #{documentType}")
    void update(AppPolicyDocument document);
}
