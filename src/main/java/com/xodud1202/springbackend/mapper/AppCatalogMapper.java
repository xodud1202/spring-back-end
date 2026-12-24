package com.xodud1202.springbackend.mapper;

import com.xodud1202.springbackend.domain.appcatalog.AppCatalogItem;
import org.apache.ibatis.annotations.*;

import java.util.List;

/** eshop.APP_CATALOG 접근을 담당합니다. */
@Mapper
public interface AppCatalogMapper {
    String COLUMNS = "APP_ID AS appId, APP_NAME AS appName, DESCRIPTION, "
        + "ICON_DATA_URL AS iconDataUrl, PRIVACY_URL AS privacyUrl, TERMS_URL AS termsUrl, "
        + "STORE_URL AS storeUrl, ANDROID_TEST_URL AS androidTestUrl, WEB_TEST_URL AS webTestUrl, DISPLAY_YN AS displayYn, RELEASE_YN AS releaseYn, SORT_ORDER AS sortOrder";

    @Select({"<script>", "SELECT " + COLUMNS + " FROM eshop.APP_CATALOG",
        "<if test='visibleOnly'> WHERE DISPLAY_YN = 'Y' </if>",
        "ORDER BY SORT_ORDER, APP_ID", "</script>"})
    List<AppCatalogItem> list(@Param("visibleOnly") boolean visibleOnly);

    @Select("SELECT " + COLUMNS + " FROM eshop.APP_CATALOG WHERE DISPLAY_YN = 'Y' "
        + "AND (ANDROID_TEST_URL IS NOT NULL OR WEB_TEST_URL IS NOT NULL) ORDER BY SORT_ORDER, APP_ID")
    List<AppCatalogItem> listTestApps();

    @Select("SELECT " + COLUMNS + " FROM eshop.APP_CATALOG WHERE APP_ID = #{appId}")
    AppCatalogItem find(@Param("appId") Long appId);

    @Select("SELECT " + COLUMNS + " FROM eshop.APP_CATALOG WHERE APP_ID = #{appId} FOR UPDATE")
    AppCatalogItem lock(@Param("appId") Long appId);

    @Insert("INSERT INTO eshop.APP_CATALOG (APP_NAME, DESCRIPTION, ICON_DATA_URL, "
        + "PRIVACY_URL, TERMS_URL, STORE_URL, ANDROID_TEST_URL, WEB_TEST_URL, DISPLAY_YN, RELEASE_YN, SORT_ORDER) VALUES "
        + "(#{appName}, #{description}, #{iconDataUrl,jdbcType=LONGVARCHAR}, "
        + "#{privacyUrl,jdbcType=VARCHAR}, #{termsUrl,jdbcType=VARCHAR}, #{storeUrl,jdbcType=VARCHAR}, #{androidTestUrl,jdbcType=VARCHAR}, #{webTestUrl,jdbcType=VARCHAR}, #{displayYn}, #{releaseYn}, #{sortOrder})")
    @Options(useGeneratedKeys = true, keyProperty = "appId", keyColumn = "APP_ID")
    void insert(AppCatalogItem item);

    @Update("UPDATE eshop.APP_CATALOG SET APP_NAME = #{appName}, DESCRIPTION = #{description}, "
        + "ICON_DATA_URL = #{iconDataUrl,jdbcType=LONGVARCHAR}, PRIVACY_URL = #{privacyUrl,jdbcType=VARCHAR}, "
        + "TERMS_URL = #{termsUrl,jdbcType=VARCHAR}, STORE_URL = #{storeUrl,jdbcType=VARCHAR}, ANDROID_TEST_URL = #{androidTestUrl,jdbcType=VARCHAR}, WEB_TEST_URL = #{webTestUrl,jdbcType=VARCHAR}, "
        + "DISPLAY_YN = #{displayYn}, RELEASE_YN = #{releaseYn}, SORT_ORDER = #{sortOrder} WHERE APP_ID = #{appId}")
    void update(AppCatalogItem item);
}