package org.stvnadore.plugin.documentation;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.core.StvnVocabulary;
import org.stvnadore.plugin.psi.StvnPsiLiteralEvaluator;
import org.stvnadore.plugin.settings.StvnSettings;

import java.math.BigInteger;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * Utility for BigInteger temporal tick de-scaling, 12h/24h UTC formatting,
 * and magnitude discrepancy analysis for {@code :TimeEpoch} literals.
 */
@NullMarked
public final class StvnTimeEpochFormatter {

    private static final BigInteger THOUSAND = BigInteger.valueOf(1000L);
    private static final BigInteger MILLION = BigInteger.valueOf(1_000_000L);
    private static final BigInteger BILLION = BigInteger.valueOf(1_000_000L * 1000L);
    private static final BigInteger SECONDS_PER_DAY = BigInteger.valueOf(86_400L);
    private static final BigInteger DAYS_0000_TO_1970 = BigInteger.valueOf(719_468L);
    private static final BigInteger DAYS_PER_400Y_ERA = BigInteger.valueOf(146_097L);
    private static final BigInteger DAYS_PER_400Y_MINUS_ONE = BigInteger.valueOf(146_096L);
    private static final BigInteger FOUR_HUNDRED = BigInteger.valueOf(400L);
    private static final BigInteger YEAR_9999 = BigInteger.valueOf(9_999L);

    private static final BigInteger INSTANT_MAX_SECONDS = BigInteger.valueOf(31556889864403199L);
    private static final BigInteger INSTANT_MIN_SECONDS = BigInteger.valueOf(-31557014167219200L);

    private static final DateTimeFormatter DATE_PART_FORMATTER =
        DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy, 'at' ", Locale.US);

    private StvnTimeEpochFormatter() {}

    /**
     * Temporal epoch de-scaling and formatting result.
     *
     * @param formattedUtc human-readable UTC timestamp
     * @param isoUtcPreview deterministic ISO-8601 UTC timestamp preview (including 128-bit ticks), or null if invalid
     * @param year computed calendar year, or null if astronomical
     * @param isCivilWindowViolation true if year &lt; 1900 or year &gt; 2100
     * @param isMagnitudeMismatch true if digit length deviates from declared scale band
     * @param expectedBandDescription expected digit band (e.g. "9..10 digits for #s")
     * @param detectedBandDescription detected digit band (e.g. "13 digits (suggesting #ms)")
     * @param recommendedScale recommended scale flag if mismatch detected
     */
    public record EpochFormatResult(
        String formattedUtc,
        @Nullable String isoUtcPreview,
        @Nullable Integer year,
        boolean isCivilWindowViolation,
        boolean isMagnitudeMismatch,
        String expectedBandDescription,
        @Nullable String detectedBandDescription,
        @Nullable String recommendedScale
    ) {}

    /**
     * De-scales raw ticks via BigInteger and formats UTC representation according to active settings.
     *
     * @param rawTicks text representation of integer tick literal
     * @param scaleFlag declared scale flag (#s, #ms, #us, #ns)
     * @param hourFormat 12-hour vs 24-hour presentation format
     * @return structured formatting and magnitude analysis result
     */
    public static EpochFormatResult format(
        String rawTicks,
        String scaleFlag,
        StvnSettings.TimeEpochHourFormat hourFormat
    ) {
        String cleanTicks = rawTicks.trim();
        var ticksOpt = StvnPsiLiteralEvaluator.parseBigInteger(cleanTicks);
        if (ticksOpt.isEmpty()) {
            return new EpochFormatResult(
                "Invalid Integer Literal: " + rawTicks,
                null,
                null,
                true,
                true,
                "Valid Integer",
                null,
                null
            );
        }
        BigInteger ticks = ticksOpt.get();

        BigInteger divisor;
        long nanoMultiplier;
        int fractionDigits;
        int minExpectedDigits;
        int maxExpectedDigits;

        switch (scaleFlag) {
            case StvnVocabulary.FACET_KW_SCALE_NS -> {
                divisor = BILLION;
                nanoMultiplier = 1L;
                fractionDigits = 9;
                minExpectedDigits = 18;
                maxExpectedDigits = 19;
            }
            case StvnVocabulary.FACET_KW_SCALE_US -> {
                divisor = MILLION;
                nanoMultiplier = 1_000L;
                fractionDigits = 6;
                minExpectedDigits = 15;
                maxExpectedDigits = 16;
            }
            case StvnVocabulary.FACET_KW_SCALE_MS -> {
                divisor = THOUSAND;
                nanoMultiplier = 1_000_000L;
                fractionDigits = 3;
                minExpectedDigits = 12;
                maxExpectedDigits = 13;
            }
            default -> { // #s
                divisor = BigInteger.ONE;
                nanoMultiplier = 1_000_000_000L;
                fractionDigits = 0;
                minExpectedDigits = 9;
                maxExpectedDigits = 10;
            }
        }

        BigInteger[] divRem = ticks.divideAndRemainder(divisor);
        BigInteger sec = divRem[0];
        BigInteger rem = divRem[1];

        // Euclidean division normalization for negative epoch ticks
        if (rem.signum() < 0) {
            sec = sec.subtract(BigInteger.ONE);
            rem = rem.add(divisor);
        }

        long nanos = rem.multiply(BigInteger.valueOf(nanoMultiplier)).longValue();
        String isoUtcPreview = formatBigEpochIsoUtc(sec, nanos);

        boolean astronomical = sec.compareTo(INSTANT_MAX_SECONDS) > 0 || sec.compareTo(INSTANT_MIN_SECONDS) < 0;
        Integer year = null;
        boolean civilWindowViolation = true;
        String formattedTime;

        if (astronomical) {
            formattedTime = "Astronomical (> 1 billion years)";
        } else {
            try {
                Instant instant = Instant.ofEpochSecond(sec.longValue(), nanos);
                ZonedDateTime zdt = instant.atZone(ZoneOffset.UTC);
                year = zdt.getYear();
                civilWindowViolation = (year < 1900 || year > 2100);
                formattedTime = formatZdt(zdt, fractionDigits, hourFormat);
            } catch (DateTimeException e) {
                astronomical = true;
                formattedTime = "Astronomical (> 1 billion years)";
            }
        }

        // Magnitude band evaluation
        String decimalAbs = ticks.abs().toString(10);
        int digitCount = decimalAbs.length();

        String detectedScale = detectScaleBand(digitCount);
        boolean magnitudeMismatch = false;
        if (ticks.signum() != 0) {
            if (digitCount < minExpectedDigits || digitCount > maxExpectedDigits) {
                if (detectedScale != null && !detectedScale.equals(scaleFlag)) {
                    magnitudeMismatch = true;
                } else if (Math.abs(digitCount - minExpectedDigits) >= 3) {
                    magnitudeMismatch = true;
                }
            }
        }

        String expectedDesc = minExpectedDigits + ".." + maxExpectedDigits + " digits for " + scaleFlag;
        String digitWord = digitCount == 1 ? "1 digit" : digitCount + " digits";
        String detectedDesc = detectedScale != null
            ? digitWord + " (suggesting " + detectedScale + ")"
            : digitWord;

        return new EpochFormatResult(
            formattedTime,
            isoUtcPreview,
            year,
            civilWindowViolation,
            magnitudeMismatch,
            expectedDesc,
            detectedDesc,
            detectedScale
        );
    }

    /**
     * Formats a validated {@link Instant} as a deterministic ISO-8601 UTC timestamp,
     * omitting zero fractional seconds and preserving non-zero fractional digits up to nanoseconds.
     *
     * @param instant validated UTC instant
     * @return deterministic ISO-8601 UTC string ending in {@code Z}
     */
    public static String formatInstantIsoUtc(Instant instant) {
        return formatBigEpochIsoUtc(BigInteger.valueOf(instant.getEpochSecond()), instant.getNano());
    }

    /**
     * Formats a validated {@link Instant} into a human-readable UTC timestamp respecting the user's
     * 12-hour or 24-hour presentation setting and preserving minimal canonical sub-second precision.
     *
     * @param instant    validated UTC instant
     * @param hourFormat 12-hour vs 24-hour presentation setting
     * @return human-readable UTC string (for example, {@code Thursday, November 12, 2026, at 5:30:00 PM UTC})
     */
    public static String formatInstantHumanUtc(Instant instant, StvnSettings.TimeEpochHourFormat hourFormat) {
        int nano = instant.getNano();
        int fractionDigits;
        if (nano == 0) {
            fractionDigits = 0;
        } else if (nano % 1_000_000 == 0) {
            fractionDigits = 3;
        } else if (nano % 1_000 == 0) {
            fractionDigits = 6;
        } else {
            fractionDigits = 9;
        }
        return formatZdt(instant.atZone(ZoneOffset.UTC), fractionDigits, hourFormat);
    }

    /**
     * Formats arbitrary-precision epoch seconds and non-negative nanosecond adjustment {@code [0, 999_999_999]}
     * into a proleptic Gregorian ISO-8601 UTC string without 64-bit {@link Instant} range overflow.
     *
     * @param epochSeconds signed epoch seconds relative to {@code 1970-01-01T00:00:00Z}
     * @param nanos non-negative nanosecond-of-second in {@code [0, 999_999_999]}
     * @return deterministic ISO-8601 UTC string ending in {@code Z}
     */
    public static String formatBigEpochIsoUtc(BigInteger epochSeconds, long nanos) {
        BigInteger[] dayDiv = epochSeconds.divideAndRemainder(SECONDS_PER_DAY);
        BigInteger days = dayDiv[0];
        BigInteger secOfDay = dayDiv[1];
        if (secOfDay.signum() < 0) {
            days = days.subtract(BigInteger.ONE);
            secOfDay = secOfDay.add(SECONDS_PER_DAY);
        }
        int sod = secOfDay.intValueExact();
        int hour = sod / 3600;
        int minute = (sod % 3600) / 60;
        int second = sod % 60;

        // Hinnant proleptic Gregorian civil-from-days over exact 146,097-day (400-year) eras
        BigInteger z = days.add(DAYS_0000_TO_1970);
        BigInteger era = z.signum() >= 0
            ? z.divide(DAYS_PER_400Y_ERA)
            : z.subtract(DAYS_PER_400Y_MINUS_ONE).divide(DAYS_PER_400Y_ERA);
        int doe = z.subtract(era.multiply(DAYS_PER_400Y_ERA)).intValueExact();
        int yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365;
        BigInteger year = era.multiply(FOUR_HUNDRED).add(BigInteger.valueOf(yoe));
        int doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
        int mp = (5 * doy + 2) / 153;
        int day = doy - (153 * mp + 2) / 5 + 1;
        int month = mp < 10 ? mp + 3 : mp - 9;
        if (month <= 2) {
            year = year.add(BigInteger.ONE);
        }

        var sb = new StringBuilder(32);
        if (year.signum() < 0) {
            String absStr = year.abs().toString(10);
            sb.append('-');
            for (int pad = absStr.length(); pad < 4; pad++) {
                sb.append('0');
            }
            sb.append(absStr);
        } else if (year.compareTo(YEAR_9999) > 0) {
            sb.append('+').append(year.toString(10));
        } else {
            sb.append(String.format(Locale.US, "%04d", year.intValueExact()));
        }
        sb.append(String.format(Locale.US, "-%02d-%02dT%02d:%02d:%02d", month, day, hour, minute, second));
        if (nanos > 0) {
            String frac = String.format(Locale.US, "%09d", nanos);
            int end = frac.length();
            while (end > 0 && frac.charAt(end - 1) == '0') {
                end--;
            }
            sb.append('.').append(frac, 0, end);
        }
        sb.append('Z');
        return sb.toString();
    }

    private static final BigInteger SIGNED_INT64_MIN = BigInteger.valueOf(Long.MIN_VALUE);
    private static final BigInteger SIGNED_INT64_MAX = BigInteger.valueOf(Long.MAX_VALUE);
    private static final List<String> CANDIDATE_EPOCH_SCALES = List.of(
        StvnVocabulary.FACET_KW_SCALE_S,
        StvnVocabulary.FACET_KW_SCALE_MS,
        StvnVocabulary.FACET_KW_SCALE_US,
        StvnVocabulary.FACET_KW_SCALE_NS
    );

    /**
     * Infers the canonical {@code :TimeEpoch} scale flag ({@code #s}, {@code #ms}, {@code #us}, or
     * {@code #ns}) for an integer tick value such that {@link #format} emits zero magnitude-mismatch
     * or civil-window warnings and respects signed 64-bit vs. 128-bit {@code :TimeEpoch} widths.
     *
     * @param ticks evaluated integer tick count
     * @return inferred scale keyword (defaults to {@code #ms} for zero or unclassified near-zero values)
     */
    public static String inferScaleForTicks(BigInteger ticks) {
        if (ticks.compareTo(SIGNED_INT64_MIN) < 0 || ticks.compareTo(SIGNED_INT64_MAX) > 0) {
            return StvnVocabulary.FACET_KW_SCALE_NS;
        }
        if (ticks.signum() == 0) {
            return StvnVocabulary.FACET_KW_SCALE_MS;
        }
        String decimalTicks = ticks.toString(10);
        for (String scale : CANDIDATE_EPOCH_SCALES) {
            EpochFormatResult res = format(decimalTicks, scale, StvnSettings.TimeEpochHourFormat.HOUR_24);
            if (!res.isMagnitudeMismatch() && !res.isCivilWindowViolation()) {
                return scale;
            }
        }
        for (String scale : CANDIDATE_EPOCH_SCALES) {
            EpochFormatResult res = format(decimalTicks, scale, StvnSettings.TimeEpochHourFormat.HOUR_24);
            if (!res.isMagnitudeMismatch()) {
                return scale;
            }
        }
        String byDigits = detectScaleBand(ticks.abs().toString(10).length());
        return byDigits != null ? byDigits : StvnVocabulary.FACET_KW_SCALE_MS;
    }

    /**
     * Classifies digit length into canonical magnitude bands.
     *
     * @param digitCount count of decimal digits (excluding negative sign)
     * @return detected scale flag (#s, #ms, #us, #ns), or null if unclassified
     */
    public static @Nullable String detectScaleBand(int digitCount) {
        if (digitCount >= 9 && digitCount <= 10) return StvnVocabulary.FACET_KW_SCALE_S;
        if (digitCount >= 12 && digitCount <= 13) return StvnVocabulary.FACET_KW_SCALE_MS;
        if (digitCount >= 15 && digitCount <= 16) return StvnVocabulary.FACET_KW_SCALE_US;
        if (digitCount >= 18 && digitCount <= 19) return StvnVocabulary.FACET_KW_SCALE_NS;
        return null;
    }

    private static String formatZdt(
        ZonedDateTime zdt,
        int fractionDigits,
        StvnSettings.TimeEpochHourFormat hourFormat
    ) {
        var sb = new StringBuilder();
        sb.append(DATE_PART_FORMATTER.format(zdt));

        int hour = zdt.getHour();
        int minute = zdt.getMinute();
        int second = zdt.getSecond();
        int nano = zdt.getNano();

        if (hourFormat == StvnSettings.TimeEpochHourFormat.HOUR_12) {
            int h12 = hour % 12;
            if (h12 == 0) h12 = 12;
            String amPm = hour >= 12 ? "PM" : "AM";
            sb.append(String.format(Locale.US, "%d:%02d:%02d", h12, minute, second));
            appendFraction(sb, nano, fractionDigits);
            sb.append(" ").append(amPm).append(" UTC");
        } else {
            sb.append(String.format(Locale.US, "%02d:%02d:%02d", hour, minute, second));
            appendFraction(sb, nano, fractionDigits);
            sb.append(" UTC");
        }

        return sb.toString();
    }

    private static void appendFraction(StringBuilder sb, int nano, int fractionDigits) {
        if (fractionDigits <= 0) return;
        String nanoPadded = String.format(Locale.US, "%09d", nano);
        sb.append(".").append(nanoPadded, 0, fractionDigits);
    }
}
