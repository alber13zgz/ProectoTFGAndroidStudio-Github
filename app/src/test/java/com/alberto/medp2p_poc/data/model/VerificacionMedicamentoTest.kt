package com.alberto.medp2p_poc.data.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VerificacionMedicamentoTest {

    // La pauta suele tener el principio activo y CIMA devuelve el nombre comercial completo
    @Test
    fun mismoPrincipioActivo_coincide() {
        assertTrue(VerificacionMedicamento.coincide("Paracetamol", "PARACETAMOL CINFA 500 mg comprimidos EFG"))
        assertTrue(VerificacionMedicamento.coincide("Omeprazol 20 mg", "OMEPRAZOL NORMON 20 mg CAPSULAS DURAS"))
    }

    // Sin distinguir mayúsculas ni tildes
    @Test
    fun ignoraTildesYMayusculas() {
        assertTrue(VerificacionMedicamento.coincide("Amoxicilina", "AMOXICILÍNA SANDOZ 500 MG"))
    }

    // Una caja distinta no se da por buena, aunque compartan la forma farmacéutica o la dosis
    @Test
    fun medicamentoDistinto_noCoincide() {
        assertFalse(VerificacionMedicamento.coincide("Paracetamol", "IBUPROFENO KERN 600 mg comprimidos"))
        assertFalse(VerificacionMedicamento.coincide("Vitamina D", "OMEPRAZOL 20 mg capsulas"))
        assertFalse(VerificacionMedicamento.coincide("", "PARACETAMOL"))
    }
}
