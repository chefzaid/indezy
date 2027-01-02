package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.NetworkMeetupAttendee;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface NetworkMeetupAttendeeRepository extends JpaRepository<NetworkMeetupAttendee, Long> {

    Optional<NetworkMeetupAttendee> findByMeetupIdAndUserId(Long meetupId, Long userId);

    List<NetworkMeetupAttendee> findByMeetupIdOrderByCreatedAtAsc(Long meetupId);

    List<NetworkMeetupAttendee> findByMeetupIdInOrderByCreatedAtAsc(java.util.Collection<Long> meetupIds);

    List<NetworkMeetupAttendee> findByUserId(Long userId);

    /** Claims an event reminder atomically so concurrent HA replicas never send duplicate reminders: 1 when claimed. */
    @Modifying(flushAutomatically = true)
    @Query("update NetworkMeetupAttendee a set a.reminded = true where a.id = :id and (a.reminded is null or a.reminded = false)")
    int claimReminder(@Param("id") Long id);

    /** Batch-claims reminders for a set of attendee ids in one UPDATE; returns how many rows were claimed. */
    @Modifying(flushAutomatically = true)
    @Query("update NetworkMeetupAttendee a set a.reminded = true where a.id in :ids and (a.reminded is null or a.reminded = false)")
    int claimReminders(@Param("ids") java.util.Collection<Long> ids);

    /** Each event's answers, as (event id, status, count) rows. */
    @Query("select a.meetupId, a.status, count(a) from NetworkMeetupAttendee a group by a.meetupId, a.status")
    List<Object[]> counts();

    /** Answers for the given page of events, as (event id, status, count) rows. */
    @Query("select a.meetupId, a.status, count(a) from NetworkMeetupAttendee a where a.meetupId in :ids group by a.meetupId, a.status")
    List<Object[]> countsIn(@Param("ids") java.util.Collection<Long> ids);
}
