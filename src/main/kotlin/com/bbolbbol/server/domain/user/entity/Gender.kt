package com.bbolbbol.server.domain.user.entity

/** 온보딩 성별. 아직 입력 전은 null이다. UNDISCLOSED(비공개)는 예전에 저장된 값으로만 남고 새로 받지 않는다. */
enum class Gender { MALE, FEMALE, UNDISCLOSED }
