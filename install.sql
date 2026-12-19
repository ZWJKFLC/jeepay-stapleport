START TRANSACTION;
INSERT INTO t_pay_way (way_code, way_name) VALUES ('SP_COLLECT', 'Stapleport Collect');
INSERT INTO t_pay_interface_define
(if_code, if_name, is_mch_mode, is_isv_mode, config_page_type, isv_params, isvsub_mch_params,
normal_mch_params, way_codes, icon, bg_color, state, remark)
VALUES ('stapleport', 'Stapleport Collect', 1, 0, 1, NULL, NULL,
'[{"name":"treasury","desc":"EVM 收款地址","type":"text","verify":"required"}]',
'[{"wayCode":"SP_COLLECT"}]', '', '#176A68', 0, '仅普通商户，主机默认测试模式');
COMMIT;
