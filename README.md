# Stapleport Collect for Jeepay

面向 [Jeepay dev 3395690](https://github.com/jeequan/jeepay/tree/3395690d9fbcc46a53a40140689987b56944666a) 的第三方源码扩展，适用于单机、低并发试装。站长要重新构建 Jeepay 并在同机运行 PHP 收银台。安装后，普通商户的应用通道只需填自己控制的 EVM 收款地址。不要提供私钥、助记词或交易所充值地址。

[免安装体验测试付款](https://zwjkflc.github.io/collect-checkout/) · [下载试装包](https://github.com/ZWJKFLC/jeepay-stapleport/releases/latest)

| 收银台功能 | 测试模式 | 正式模式 |
| --- | --- | --- |
| 人民币、欧元、美元计价 | 折算 USDSP | 折算 USDT |
| 连接钱包、添加或切换网络、直接转账 | Stapleport Testnet 78756 | BNB Smart Chain 56 |
| 地址二维码、复制、倒计时、自动验款、区块浏览器 | 支持 | 支持 |
| 输入地址领取测试币、免钱包自动付款 | 支持，自动付款限 100 USDSP 以下 | 关闭 |
| Jeepay 补单 | 测试到账仍待付 | 服务端验款通过才返回成功 |

测试单随宿主规则过期。商户应用应在收到 Jeepay 的有效通知并复核订单后幂等发货。Jeepay 和本扩展不管理商品库存。暂不支持子商户、分账、退款、主动关单和自动回跳。

## 0.1.2 升级和预检

请替换新版 `bridge/public/stapleport/checkout.html`，清理缓存并刷新旧标签页。收银台会在请求发送前复核订单、账号和网络。明确拒绝后重新查单。钱包超时、结果不明或已返回交易哈希时，请先查交易和原单，切勿清除浏览器记录重付。同一浏览器、配置和站点的标签页共享付款保护。请只用一个设备、一个页面操作。浏览器需允许本地存储，并支持 Web Locks 或 IndexedDB 才能通过按钮发款。

截止时按原单再查款。查询失败保留原状态供重查。确认无款才记过期，有到账迹象的过期单转 `review`，不会按成功入账。核对时在私有库 `sp_orders` 按支付单号 `txn` 查 `ref`、`checked` 和 `state`，再比对宿主流水与原网络到账，记录处理人及处理结果。过期后新收到的迟款需人工对账。请勿公开 `secret` 和完整记录。

1. 先在隔离站升级，暂停新开 Stapleport 订单，备份插件和整个私有目录。保留原配置、SQLite、订单记录和其他支付渠道。同时更新 bridge 和 Java 通道源码，重新构建并部署支付服务，已有通道不重复执行 install.sql。
2. 在同一台 Linux 主机部署单个支付服务实例。将 Java 支付服务、PHP CLI 和专用 PHP-FPM 池设为同一受限用户，私有目录权限 700。支付服务启动后应生成 `stapleport-private/verify.sock`，由 Java 查询原生订单。路径请控制在 100 字节以内，无需开放端口或填数据库密码。
3. 在 bridge 目录用收银服务用户运行 `php stapleport-preflight.php`。核对输出的网络和 `preflight OK`。此命令不创建订单或转账。失败时先核对 PHP 扩展、目录权限、环境配置和未结订单。切网前需处理原网络未结单，误切后请恢复原模式并对账。测试站和正式站分开部署。
4. 测试模式下新建一个订单，确认能看到二维码。在宿主中关闭订单或换用其他渠道，旧页应在下次核对后隐藏地址并拒绝付款。再用新订单验证测试币到账不发货，确认其他渠道仍按原流程工作。无法核验时切勿继续付款。
5. 更换收款钱包只影响新订单，旧单按原地址核验。任一路检测到入账后都不会重新开放付款。部分到账、迟到或收款状态冲突请人工核对，切勿按原金额重付。已复制或截图的链上地址无法撤销。

本版回归使用本地模拟收款，历史测试链记录见下文。未做主网实付。

## 隔离测试站

1. 备份代码和数据库。将本包的 jeepay-core 和 jeepay-payment 两个目录合并至上述版本源码根目录，保留原文件。使用 JDK 17、Maven 和宿主原有构建流程，先在根目录执行 `mvn -pl jeepay-payment -am compile`。按站点流程重新打包、部署所有依赖 core 的服务，以便后台和支付服务都能找到通道参数类。
2. 使用 64 位 PHP 8.2+、cURL、PDO SQLite 和 PHP-FPM，把 bridge 复制到 /opt/jeepay-collect/bridge。代码和配置仅管理员可写。CLI 与 FPM 需共享同一私有 SQLite 目录，可用独立的同一低权限服务用户。初次安装在 bridge 中执行下列命令，再把 settings.php 的 origin 改成收银站 HTTPS 根地址，末尾无斜杠。将私有数据目录和数据库的读写权交给服务用户，保护 settings.php，私有目录不可通过 Web 访问。

```sh
umask 077
mkdir stapleport-private
cp settings.example.php stapleport-private/settings.php
touch stapleport-private/test.sqlite
```

3. 在独立 HTTPS 站点只开放这两个 GET 路由。替换 FPM 套接字，保留原始 REQUEST_URI。不要记录带订单令牌的 URL，不要向外开放 CLI 脚本或数据库。

```nginx
location ~ "^/stapleport/(checkout|status)/[a-f0-9]{48}/$" {
    access_log off;
    include fastcgi_params;
    fastcgi_param SCRIPT_FILENAME /opt/jeepay-collect/bridge/public/stapleport/index.php;
    fastcgi_pass unix:/run/php/php8.2-fpm.sock;
}
location / { return 404; }
```

4. 支付服务默认配置如下。两个 mode 必须一致。Java 通过固定的绝对路径启动 PHP CLI，订单参数经标准输入传递。PHP 需要系统根证书、准确时间和外部 HTTPS 访问能力。

```properties
stapleport.php=/usr/bin/php
stapleport.script=/opt/jeepay-collect/bridge/order.php
stapleport.mode=test
```

5. 在无同名支付方式和接口的隔离库执行一次 install.sql，遇错回滚。接口默认禁用。由站长启用 stapleport，给普通商户应用配置收款地址、开通 SP_COLLECT 并设置费率。按宿主流程刷新缓存。用原有签名统一下单接口传入 `wayCode=SP_COLLECT`、`currency=EUR`、`amount=85`，金额单位为分。建议有效期至少 1800 秒。按返回的 payData 打开收银页，核对金额、网络、地址及期限。钱包有警告时停止操作。
6. 选择免钱包付款，等待测试到账，再查 Jeepay 订单应仍为支付中，无成功通知。请给试装店单独配置路由，勿混用正式商户。卸载时先关闭新订单，保留旧配置、数据库和通道代码直至对账完成。

## 运行边界

- CNY、EUR 使用 Frankfurter 提供的 ECB 参考汇率，接受最近四天以内的报价。USD 按 1 比 1 计，折算向上取整到分。重试沿用原报价和地址。
- 正式环境须单独部署，两处 mode 都改为 bsc，并单独创建 bsc.sqlite。付款币种为 [BSC USDT](https://bscscan.com/token/0x55d398326f99059fF775485246999027B3197955)，买家另需 BNB。订单地址到账后还需[归集到收款钱包](https://collect.stapleport.com/developers/guides/sweep-costs/)。启用前评估成本和小额订单限制。
- 验款比对 Collect 订单与链上已确认区块的到账增量。原订单号、通道单号、商户、应用、收款地址、金额、币种和期限须匹配。以两侧较早期限为准。超付、过期、迟到、异常和配置变更需人工对账。不要凭页面或交易哈希发货。
- 正式模式中，前 10 分钟由单线程每批最多 20 单轮转，完成一批后等待 12 秒。之后由 Jeepay 的 PayOrderReissueTask 接手，请保持宿主定时任务开启。均使用原生 ChannelOrderReissueService。PHP 进程并发上限 4，超时 45 秒。监控积压和超时，未做集群或负载测试。

## 验收范围

- JDK 17 下 7 个 Maven 模块编译通过。用上游两张原表的 DDL 在 MariaDB 10.11 验证 install.sql。用真实参数工厂、支付服务和补单服务运行两种模式，替换外部网络、数据库更新和商户通知。重复成功只触发一次模拟确认。将 CP 设为已编译的 Jeepay 运行时绝对类路径后执行 `sh tests/check.sh`。
- 在 bridge/ui 执行 `npm ci --ignore-scripts && npm test && npm run build`。钱包交互测试使用模拟提供者。收银页附预构建产物。
- 本机 Java 支付服务创建 0.85 EUR 订单，移动尺寸 Chromium 免钱包实付 [0.91 USDSP](https://blockscan-test.stapleport.com/tx/0x4f5653ace9858dc9687f0f23a84916ca40be07175c3f923593fc62ab969a571b)。收银台识别到账，Java 通道查单仍为 WAITING。未运行完整管理后台、跨服务通知、真实钱包扩展或主网实付。

Need help with setup or a test payment? Use `/ask` in [Collect support on Discord](https://discord.gg/R2mCNM9GgT). Keep keys, checkout links and customer details private.
