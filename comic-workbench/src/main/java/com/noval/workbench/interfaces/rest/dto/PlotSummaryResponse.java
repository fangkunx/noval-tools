package com.noval.workbench.interfaces.rest.dto;

/**
 * 剧情梗概推理响应
 */
public class PlotSummaryResponse {
    private String plotSummary;

    public PlotSummaryResponse() {
    }

    public PlotSummaryResponse(String plotSummary) {
        this.plotSummary = plotSummary;
    }

    public String getPlotSummary() {
        return plotSummary;
    }

    public void setPlotSummary(String plotSummary) {
        this.plotSummary = plotSummary;
    }
}
