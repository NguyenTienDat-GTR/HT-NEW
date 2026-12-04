package phucuong.ht.modules.training.courseTeam.service;

import org.junit.jupiter.api.Test;
import phucuong.ht.modules.training.courseTeam.service.TeamDivisionPlanner.Gender;
import phucuong.ht.modules.training.courseTeam.service.TeamDivisionPlanner.Member;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TeamDivisionPlannerTest {

    private static List<Member> members(int deaneries, int perDeanery, int femaleEvery) {
        List<Member> list = new ArrayList<>();
        int index = 0;
        for (int d = 0; d < deaneries; d++) {
            for (int i = 0; i < perDeanery; i++) {
                list.add(new Member("m" + index, "d" + d, "p" + d + "-" + i, index % femaleEvery == 0 ? Gender.FEMALE : Gender.MALE));
                index++;
            }
        }
        return list;
    }

    @Test
    void randomDivisionBalancesSizeAndGender() {
        List<Member> members = members(5, 20, 2); // 100 người, 50 nữ
        List<List<String>> teams = TeamDivisionPlanner.plan(members, 7, 15, null, new Random(1));
        Map<String, Gender> gender = new HashMap<>();
        members.forEach(member -> gender.put(member.id(), member.gender()));
        int assigned = 0;
        for (List<String> team : teams) {
            assigned += team.size();
            assertTrue(team.size() == 14 || team.size() == 15);
            long female = team.stream().filter(id -> gender.get(id) == Gender.FEMALE).count();
            assertTrue(Math.abs(female - team.size() / 2.0) <= 1.0, "lệch giới tính: " + female + "/" + team.size());
        }
        assertEquals(100, assigned);
    }

    @Test
    void unitLimitKeepsEachTeamWithinLimit() {
        List<Member> members = members(6, 12, 2); // 72 người, 6 giáo hạt
        Map<String, String> unit = new HashMap<>();
        members.forEach(member -> unit.put(member.id(), member.unit()));
        List<List<String>> teams = TeamDivisionPlanner.plan(members, 6, 12, 2, new Random(7));
        Set<String> all = new HashSet<>();
        for (List<String> team : teams) {
            assertEquals(12, team.size());
            Set<String> units = new HashSet<>();
            team.forEach(id -> units.add(unit.get(id)));
            assertTrue(units.size() <= 2, "đội có " + units.size() + " đơn vị");
            all.addAll(team);
        }
        assertEquals(72, all.size());
    }

    @Test
    void rejectsImpossibleConfigurations() {
        List<Member> members = members(6, 12, 2);
        assertThrows(IllegalArgumentException.class, () -> TeamDivisionPlanner.plan(members, 2, 12, null, new Random(1)));
        assertThrows(IllegalArgumentException.class, () -> TeamDivisionPlanner.plan(members, 2, 40, 2, new Random(1)));
        assertThrows(IllegalArgumentException.class, () -> TeamDivisionPlanner.plan(members, 100, 1, null, new Random(1)));
    }

    @Test
    void unitLimitPrefersDifferentParishesWithinTheSameDeanery() {
        List<Member> members = List.of(
                new Member("a", "d1", "p1", Gender.MALE),
                new Member("b", "d1", "p2", Gender.MALE),
                new Member("c", "d1", "p3", Gender.MALE),
                new Member("d", "d2", "p4", Gender.MALE),
                new Member("e", "d2", "p5", Gender.MALE),
                new Member("f", "d2", "p6", Gender.MALE));
        Map<String, Member> byId = new HashMap<>();
        members.forEach(member -> byId.put(member.id(), member));

        List<List<String>> teams = TeamDivisionPlanner.plan(members, 2, 3, 2, new Random(3));
        for (List<String> team : teams) {
            Set<String> parishes = new HashSet<>();
            team.forEach(id -> assertTrue(parishes.add(byId.get(id).parish()), "giáo xứ bị trùng trong đội: " + team));
        }
    }

    @Test
    void parishDiversityAvoidsDuplicateParishWhenPossibleAndStillAssignsEveryoneWhenNot() {
        List<Member> possible = List.of(
                new Member("a", "d1", "p1", Gender.MALE), new Member("b", "d1", "p1", Gender.MALE),
                new Member("c", "d1", "p2", Gender.MALE), new Member("d", "d2", "p3", Gender.MALE));
        List<List<String>> spread = TeamDivisionPlanner.plan(possible, 2, 2, null, true, new Random(5));
        for (List<String> team : spread) {
            long p1 = team.stream().filter(id -> id.equals("a") || id.equals("b")).count();
            assertTrue(p1 <= 1, "có thể tránh trùng xứ nhưng vẫn trùng: " + team);
        }

        List<Member> unavoidable = List.of(
                new Member("a", "d1", "p1", Gender.MALE), new Member("b", "d1", "p1", Gender.MALE),
                new Member("c", "d1", "p1", Gender.MALE), new Member("d", "d1", "p1", Gender.MALE),
                new Member("e", "d1", "p1", Gender.MALE));
        List<List<String>> soft = TeamDivisionPlanner.plan(unavoidable, 2, 3, null, true, new Random(5));
        assertEquals(5, soft.stream().mapToInt(List::size).sum());
    }

    @Test
    void parishDiversityPrefersDifferentDeaneriesBeforeDifferentParishes() {
        List<Member> members = List.of(
                new Member("a", "d1", "p1", Gender.MALE),
                new Member("b", "d1", "p2", Gender.MALE),
                new Member("c", "d2", "p3", Gender.MALE),
                new Member("d", "d3", "p4", Gender.MALE),
                new Member("e", "d4", "p5", Gender.MALE));
        Map<String, Member> byId = new HashMap<>();
        members.forEach(member -> byId.put(member.id(), member));

        List<String> team = TeamDivisionPlanner.plan(members, 1, 5, null, true, new Random(11)).getFirst();
        Set<String> deaneries = new HashSet<>();
        Set<String> parishes = new HashSet<>();
        team.forEach(id -> {
            deaneries.add(byId.get(id).unit());
            parishes.add(byId.get(id).parish());
        });
        // Năm người nhưng chỉ có bốn giáo hạt: người phải trùng hạt vẫn ở một giáo xứ khác.
        assertEquals(4, deaneries.size());
        assertEquals(5, parishes.size());
    }
}
