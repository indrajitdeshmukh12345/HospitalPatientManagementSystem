package com.clinic.records.data

/**
 * A starting point so the first day is not empty. The doctor must check these lists and can edit
 * them under Settings. They are generic names and commonly sold strengths, not advice.
 */
object StarterLists {
    val complaints = listOf(
        "Fever", "Cough", "Cold", "Body ache", "Headache", "Sore throat", "Stomach pain", "Loose motions",
        "Vomiting", "Acidity", "Back pain", "Joint pain", "Weakness", "Giddiness", "Itching", "Breathlessness",
        "BP check", "Sugar check", "Follow-up",
    )
    val diagnoses = listOf(
        "Viral fever", "Upper respiratory infection", "Acute bronchitis", "Pharyngitis", "Gastroenteritis",
        "Acid peptic disease", "Hypertension", "Type 2 diabetes", "Hypothyroidism", "Asthma", "Allergic rhinitis",
        "Urinary tract infection", "Migraine", "Anaemia", "Fungal skin infection", "Muscle strain", "Osteoarthritis",
    )
    val medicines = listOf(
        "Paracetamol" to "500 mg|650 mg|250 mg/5 ml", "Ibuprofen" to "200 mg|400 mg", "Diclofenac" to "50 mg|1% gel",
        "Aceclofenac" to "100 mg", "Tramadol" to "50 mg", "Amoxicillin" to "250 mg|500 mg",
        "Amoxicillin + clavulanic acid" to "375 mg|625 mg", "Azithromycin" to "250 mg|500 mg", "Cefixime" to "100 mg|200 mg",
        "Cefpodoxime" to "100 mg|200 mg", "Ciprofloxacin" to "250 mg|500 mg", "Ofloxacin" to "200 mg|400 mg",
        "Doxycycline" to "100 mg", "Metronidazole" to "200 mg|400 mg", "Nitrofurantoin" to "100 mg",
        "Fluconazole" to "150 mg", "Clotrimazole" to "1% cream", "Albendazole" to "400 mg", "Aciclovir" to "400 mg|800 mg|5% cream",
        "Cetirizine" to "5 mg|10 mg", "Levocetirizine" to "5 mg", "Fexofenadine" to "120 mg|180 mg",
        "Chlorpheniramine" to "4 mg", "Montelukast" to "4 mg|5 mg|10 mg", "Ambroxol" to "30 mg|75 mg",
        "Dextromethorphan" to "10 mg/5 ml", "Salbutamol" to "2 mg|4 mg|100 mcg inhaler", "Budesonide" to "100 mcg inhaler|200 mcg inhaler",
        "Prednisolone" to "5 mg|10 mg|20 mg", "Omeprazole" to "20 mg", "Pantoprazole" to "40 mg", "Rabeprazole" to "20 mg",
        "Famotidine" to "20 mg|40 mg", "Domperidone" to "10 mg", "Ondansetron" to "4 mg|8 mg", "Dicyclomine" to "10 mg|20 mg",
        "Loperamide" to "2 mg", "Oral rehydration salts" to "1 sachet", "Zinc" to "20 mg", "Lactulose" to "10 g/15 ml",
        "Amlodipine" to "2.5 mg|5 mg|10 mg", "Telmisartan" to "20 mg|40 mg|80 mg", "Losartan" to "25 mg|50 mg",
        "Enalapril" to "2.5 mg|5 mg|10 mg", "Metoprolol succinate" to "25 mg|50 mg", "Atenolol" to "25 mg|50 mg",
        "Hydrochlorothiazide" to "12.5 mg|25 mg", "Furosemide" to "40 mg", "Atorvastatin" to "10 mg|20 mg|40 mg",
        "Rosuvastatin" to "5 mg|10 mg|20 mg", "Aspirin" to "75 mg|150 mg", "Clopidogrel" to "75 mg",
        "Metformin" to "500 mg|850 mg|1000 mg", "Glimepiride" to "1 mg|2 mg", "Gliclazide" to "40 mg|80 mg",
        "Sitagliptin" to "50 mg|100 mg", "Vildagliptin" to "50 mg", "Levothyroxine" to "25 mcg|50 mcg|75 mcg|100 mcg",
        "Ferrous sulphate + folic acid" to "100 mg + 0.5 mg", "Folic acid" to "5 mg", "Calcium + vitamin D3" to "500 mg + 250 IU",
        "Vitamin D3" to "60000 IU", "Vitamin B complex" to "1 tablet", "Methylcobalamin" to "500 mcg|1500 mcg",
    )
}
