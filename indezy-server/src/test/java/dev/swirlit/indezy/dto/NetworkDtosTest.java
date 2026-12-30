package dev.swirlit.indezy.dto;

import dev.swirlit.indezy.model.enums.NetworkPostKind;
import dev.swirlit.indezy.model.enums.NetworkReaction;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class NetworkDtosTest {

    @Test
    void coversAllNullableCompactConstructorsToStringsAndIsEmptyBranches() {
        var now = LocalDateTime.of(2026, 12, 1, 10, 0);
        var card = new NetworkDtos.MemberCard("alice", "Alice", "Martin", null, null, List.of(), null, false, null, null, List.of(), false);

        var post = new NetworkDtos.Post(1L, card, "hi", List.of(), now, true, 0, false, 0, false, false, false,
            null, 0, false, NetworkPostKind.POST, null, null, null, null, List.of(), null, null, null, null, null);
        assertThat(post.files()).isEmpty();

        assertThat(new NetworkDtos.NewComment(null, null).toString()).isEqualTo("NewComment[length=0]");
        assertThat(new NetworkDtos.NewComment("hey", 1L).toString()).isEqualTo("NewComment[length=3]");

        var orig = new NetworkDtos.Original(2L, card, "orig", now, true, NetworkPostKind.POST, 0, null);
        assertThat(orig.fileNames()).isEmpty();
        assertThat(orig.toString()).isEqualTo("Original[id=2]");

        assertThat(new NetworkDtos.NewPost(null, NetworkPostKind.POST, null, null, null).toString())
            .isEqualTo("NewPost[length=0, kind=POST]");
        assertThat(new NetworkDtos.NewPost("abc", NetworkPostKind.POST, null, null, List.of()).toString())
            .isEqualTo("NewPost[length=3, kind=POST]");

        assertThat(new NetworkDtos.NewPoll(null, 3).choices()).isNull();
        assertThat(new NetworkDtos.NewPoll(List.of("A", "B"), 3).choices()).containsExactly("A", "B");

        var draft4 = new NetworkDtos.Draft(5L, "text", Instant.EPOCH, now);
        assertThat(draft4.kind()).isEqualTo(NetworkPostKind.POST);
        var draftNullFiles = new NetworkDtos.Draft(6L, "text", null, now, NetworkPostKind.POST, null, null, null, null);
        assertThat(draftNullFiles.files()).isEmpty();

        assertThat(new NetworkDtos.DraftRequest(null, null).toString()).isEqualTo("DraftRequest[length=0]");
        assertThat(new NetworkDtos.DraftRequest("abc", null).toString()).isEqualTo("DraftRequest[length=3]");
        assertThat(new NetworkDtos.ExportedComment(9L, null, "body", now).toString()).isEqualTo("ExportedComment[postId=9]");
        assertThat(new NetworkDtos.Impressions(null).ids()).isNull();

        var pv = new NetworkDtos.PageViews(3, 1, List.of(), 0, false);
        assertThat(pv.page()).isZero();
        assertThat(pv.more()).isFalse();

        var liker = new NetworkDtos.Liker("alice", "Alice", "M", null, null, null, null, false, null, null, null, false, NetworkReaction.LIKE);
        assertThat(liker.stack()).isEmpty();
        assertThat(liker.languages()).isEmpty();

        var line = new NetworkDtos.DigestLine(10L, "Alice", "excerpt", 4);
        assertThat(line.toString()).isEqualTo("DigestLine[postId=10]");
        assertThat(new NetworkDtos.DigestPost("java", "Alice", "ex", 2).toString()).isEqualTo("DigestPost[tag=java, likes=2]");

        assertThat(NetworkDtos.NetworkWeek.NONE.isEmpty()).isTrue();
        assertThat(new NetworkDtos.NetworkWeek("a", List.of(line), List.of(), 0, List.of(), 0).isEmpty()).isFalse();
        assertThat(new NetworkDtos.NetworkWeek("a", List.of(), List.of(line), 0, List.of(), 0).isEmpty()).isFalse();
        assertThat(new NetworkDtos.NetworkWeek("a", List.of(), List.of(), 1, List.of(), 0).isEmpty()).isFalse();
        assertThat(new NetworkDtos.NetworkWeek("a", List.of(), List.of(), 0, List.of(), 1).isEmpty()).isFalse();

        assertThat(new NetworkDtos.ConfidentialityCheck(null).toString()).isEqualTo("ConfidentialityCheck[length=0]");
        assertThat(new NetworkDtos.ConfidentialityCheck("hello").toString()).isEqualTo("ConfidentialityCheck[length=5]");
    }
}
