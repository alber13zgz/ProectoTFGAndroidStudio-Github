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

    // El laboratorio no cuenta: la misma marca de laboratorio fabrica medicamentos distintos
    @Test
    fun mismoLaboratorioDistintoMedicamento_noCoincide() {
        assertFalse(VerificacionMedicamento.coincide("PARACETAMOL CINFA 500 mg comprimidos EFG", "IBUPROFENO CINFA 600 mg comprimidos"))
        assertFalse(VerificacionMedicamento.coincide("Omeprazol Normon", "PANTOPRAZOL NORMON 40 mg"))
    }

    // El mismo principio activo de otro laboratorio sí es la caja correcta
    @Test
    fun mismoMedicamentoOtroLaboratorio_coincide() {
        assertTrue(VerificacionMedicamento.coincide("PARACETAMOL CINFA 500 mg comprimidos EFG", "PARACETAMOL NORMON 500 mg comprimidos"))
    }

    // Las letras sueltas también cuentan: vitamina D no es vitamina B12
    @Test
    fun letrasCortas_distinguenVariantes() {
        assertTrue(VerificacionMedicamento.coincide("Vitamina D", "VITAMINA D3 KERN 1000 UI"))
        assertFalse(VerificacionMedicamento.coincide("Vitamina D", "VITAMINA B12 NORMON"))
    }
}
