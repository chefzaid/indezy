package dev.swirlit.indezy.dto;

import dev.swirlit.indezy.model.enums.CommuteUnavailable;
import dev.swirlit.indezy.model.enums.TravelMode;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.math.BigDecimal;

/**
 * A mission's commute from home (see docs/features.md#commute-time-sorting): one trip's time and distance, the days on
 * site a month by its work mode, and the time it costs a month, there and back; or why it has no time.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CommuteInfoDto {
    private Long projectId;
    private String projectRole;
    @ToString.Exclude
    private String clientName;
    @ToString.Exclude
    private String origin;
    @ToString.Exclude
    private String destination;
    private TravelMode travelMode;
    private Integer durationInSeconds;
    private String durationText;
    /** One trip at rush hour (a weekday at 8:30), when known: the monthly commute counts it. */
    private Integer rushDurationInSeconds;
    private Integer distanceInMeters;
    private String distanceText;
    /** A fully remote mission: no day on site counted, though its trip is shown. */
    private boolean remote;
    /** Days on site a month: as the mission states them, else 20 on site and 10 hybrid. */
    private Integer onsiteDaysPerMonth;
    /** The commute's time a month, there and back on each day on site, at rush hour when known; 0 for a remote mission. */
    private Integer monthlySeconds;
    /** Estimated from the straight line between the two addresses, without Google: no road was looked up. */
    private boolean estimated;
    /** Whether the trip at rush hour takes longer than the profile's longest for its mode; null without both or when remote. */
    private Boolean beyondMaximum;
    /**
     * What a day on site costs to get there, in euros, from the profile: the round trip's kilometres at its rate by car,
     * its monthly pass spread over the days on site by public transport; null without the setting or a trip.
     */
    private BigDecimal dailyCost;
    /** Why there is no time, when there is none. */
    private CommuteUnavailable unavailable;
}
