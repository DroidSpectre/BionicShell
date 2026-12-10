package com.bionic.shell;

public final class Sampling {
    public static final Sampling GENERIC = new Sampling(0.7, 0.95, 40, 0.05, 1.0, 0.0);

    private final double mTemperature;
    private final double mTopP;
    private final int mTopK;
    private final double mMinP;
    private final double mRepeatPenalty;
    private final double mPresencePenalty;

    public Sampling(double temperature, double topP, int topK, double minP,
                    double repeatPenalty, double presencePenalty) {
        mTemperature = temperature;
        mTopP = topP;
        mTopK = topK;
        mMinP = minP;
        mRepeatPenalty = repeatPenalty;
        mPresencePenalty = presencePenalty;
    }

    public double getTemperature() {
        return mTemperature;
    }

    public double getTopP() {
        return mTopP;
    }

    public int getTopK() {
        return mTopK;
    }

    public double getMinP() {
        return mMinP;
    }

    public double getRepeatPenalty() {
        return mRepeatPenalty;
    }

    public double getPresencePenalty() {
        return mPresencePenalty;
    }

    public String describe() {
        return "temp=" + mTemperature
                + " top_p=" + mTopP
                + " top_k=" + mTopK
                + " min_p=" + mMinP
                + " repeat=" + mRepeatPenalty
                + " presence=" + mPresencePenalty;
    }
}
