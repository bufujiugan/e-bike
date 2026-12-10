package com.bike.server.order;

import com.bike.server.common.BusinessException;

public enum OrderSalesChannel {
    CHINA_DOMESTIC(SalesType.DOMESTIC, "DOMESTIC", "国内内销"),
    CHINA_EXPORT(SalesType.EXPORT, "EXPORT", "国内外销"),
    CZECH_DOMESTIC(SalesType.EUROPE, "DOMESTIC", "欧洲内销"),
    CZECH_EXPORT(SalesType.EUROPE, "EXPORT", "欧洲外销");

    private final String salesType;
    private final String tradeType;
    private final String label;

    OrderSalesChannel(String salesType, String tradeType, String label) {
        this.salesType = salesType;
        this.tradeType = tradeType;
        this.label = label;
    }

    public String salesType() { return salesType; }
    public String label() { return label; }

    public void requireMatchingPi(String piSalesType, String piTradeType) {
        if (this == CHINA_DOMESTIC || !salesType.equals(piSalesType) || !tradeType.equals(piTradeType)) {
            throw new BusinessException("PI_ORDER_SALES_TYPE_MISMATCH", "来源订单已确定为「" + label + "」，请在对应渠道办理");
        }
    }
}
