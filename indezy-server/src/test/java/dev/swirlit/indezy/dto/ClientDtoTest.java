package dev.swirlit.indezy.dto;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ClientDtoTest {

    @Test
    void normalizesSirenSiretAndVatAndDerivesBetweenThem() {
        ClientDto dto = new ClientDto();
        dto.setSiren("123 456 789");
        assertThat(dto.getSiren()).isEqualTo("123456789");
        assertThat(dto.getSiret()).isNull();

        // 14-digit value passed to setSiren populates unset siret and derives 9-digit siren
        ClientDto from14 = new ClientDto();
        from14.setSiren("552 100 554 00012");
        assertThat(from14.getSiren()).isEqualTo("552100554");
        assertThat(from14.getSiret()).isEqualTo("55210055400012");

        // Existing siret is not overwritten when 14-digit value is passed to setSiren
        from14.setSiren("999 888 777 00099");
        assertThat(from14.getSiren()).isEqualTo("999888777");
        assertThat(from14.getSiret()).isEqualTo("55210055400012");

        // setSiret derives siren when null, preserves existing siren, handles null & non-14-digit values
        ClientDto fromSiret = new ClientDto();
        fromSiret.setSiret("111 222 333 44455");
        assertThat(fromSiret.getSiret()).isEqualTo("11122233344455");
        assertThat(fromSiret.getSiren()).isEqualTo("111222333");

        fromSiret.setSiret("999 888 777 66655");
        assertThat(fromSiret.getSiren()).isEqualTo("111222333");

        fromSiret.setSiret("12345");
        assertThat(fromSiret.getSiret()).isEqualTo("12345");
        fromSiret.setSiret(null);
        assertThat(fromSiret.getSiret()).isNull();
        fromSiret.setSiren("   ");
        assertThat(fromSiret.getSiren()).isNull();

        dto.setVatNumber(" fr 12 345 678 901 ");
        assertThat(dto.getVatNumber()).isEqualTo("FR12345678901");
    }
}
