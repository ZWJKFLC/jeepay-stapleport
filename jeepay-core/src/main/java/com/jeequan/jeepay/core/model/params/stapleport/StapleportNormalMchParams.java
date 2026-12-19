package com.jeequan.jeepay.core.model.params.stapleport;

import com.alibaba.fastjson.JSONObject;
import com.jeequan.jeepay.core.model.params.NormalMchParams;

public final class StapleportNormalMchParams extends NormalMchParams {
    private String treasury;

    public String getTreasury() {
        return treasury;
    }

    public void setTreasury(String treasury) {
        this.treasury = treasury;
    }

    @Override
    public String deSenData() {
        return JSONObject.toJSONString(this);
    }
}
